package org.avni_integration_service.tanuh.worker;

import org.apache.log4j.Logger;
import org.avni_integration_service.avni.domain.GeneralEncounter;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.avni.repository.AvniEncounterRepository;
import org.avni_integration_service.avni.repository.AvniSubjectRepository;
import org.avni_integration_service.integration_data.domain.AvniEntityType;
import org.avni_integration_service.integration_data.repository.ErrorRecordRepository;
import org.avni_integration_service.integration_data.repository.IntegratingEntityStatusRepository;
import org.avni_integration_service.tanuh.config.TanuhConfig;
import org.avni_integration_service.tanuh.config.TanuhContextProvider;
import org.avni_integration_service.tanuh.domain.TanuhConcepts;
import org.avni_integration_service.tanuh.domain.TanuhConcepts.Concept;
import org.avni_integration_service.tanuh.dqs.DiabetesScreeningRecord;
import org.avni_integration_service.tanuh.dqs.DqsClient;
import org.avni_integration_service.tanuh.dqs.DqsException;
import org.avni_integration_service.tanuh.dqs.DqsResult;
import org.avni_integration_service.tanuh.dqs.RegistrationRecord;
import org.avni_integration_service.tanuh.service.TanuhErrorService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Date;

// Each new or edited Diabetes Screening and Type 1 Diabetes Screening goes to the data quality service as a
// diabetes_screening record naming its form, and the QC verdict is written back to it, as for breast cancer screenings.
// Nothing goes to Tanuh's model. Both are plain encounters, each read from its own cursor. Only an organisation whose
// mapping rows name them has them read, and only while the data quality check is on: with it off the cursors stay where
// they are, so turning the check on sends the screenings made meanwhile.
@Component
public class DiabetesScreeningWorker {
    public static final String CURSOR_ENTITY_TYPE = "TanuhDiabetesScreening";
    public static final String TYPE_1_CURSOR_ENTITY_TYPE = "TanuhType1DiabetesScreening";
    private static final Logger logger = Logger.getLogger(DiabetesScreeningWorker.class);
    private static final String WHAT = "Diabetes screening";

    private final AvniEncounterRepository avniEncounterRepository;
    private final AvniSubjectRepository avniSubjectRepository;
    private final DqsClient dqsClient;
    private final TanuhErrorService tanuhErrorService;
    private final ErrorRecordRepository errorRecordRepository;
    private final TanuhContextProvider tanuhContextProvider;
    private final Clock clock;
    private final EncounterCursorWalker walker;

    @Autowired
    public DiabetesScreeningWorker(AvniEncounterRepository avniEncounterRepository, AvniSubjectRepository avniSubjectRepository,
                                   DqsClient dqsClient, TanuhErrorService tanuhErrorService, ErrorRecordRepository errorRecordRepository,
                                   IntegratingEntityStatusRepository integratingEntityStatusRepository,
                                   TanuhContextProvider tanuhContextProvider) {
        this(avniEncounterRepository, avniSubjectRepository, dqsClient, tanuhErrorService, errorRecordRepository,
                integratingEntityStatusRepository, tanuhContextProvider, Clock.systemUTC(), EncounterCursorWalker.PAGE_SIZE);
    }

    DiabetesScreeningWorker(AvniEncounterRepository avniEncounterRepository, AvniSubjectRepository avniSubjectRepository,
                            DqsClient dqsClient, TanuhErrorService tanuhErrorService, ErrorRecordRepository errorRecordRepository,
                            IntegratingEntityStatusRepository integratingEntityStatusRepository,
                            TanuhContextProvider tanuhContextProvider, Clock clock, int pageSize) {
        this.avniEncounterRepository = avniEncounterRepository;
        this.avniSubjectRepository = avniSubjectRepository;
        this.dqsClient = dqsClient;
        this.tanuhErrorService = tanuhErrorService;
        this.errorRecordRepository = errorRecordRepository;
        this.tanuhContextProvider = tanuhContextProvider;
        this.clock = clock;
        this.walker = new EncounterCursorWalker(avniEncounterRepository, integratingEntityStatusRepository, pageSize);
    }

    // Oldest first from each form's cursor, which the organisation's setup script creates. The two forms share nothing,
    // so a fault on one, such as a missing cursor, does not keep the other from being read; the first fault is thrown,
    // with the second attached, as the main job does with its passes.
    public void processNew() {
        TanuhConcepts concepts = tanuhContextProvider.getConcepts();
        if (!concepts.hasDiabetesScreening()) return;
        if (!tanuhContextProvider.get().isDataQualityCheckOn()) {
            logger.info("The data quality check is off: diabetes screenings are not read");
            return;
        }
        RuntimeException failure = null;
        try {
            walker.walk(CURSOR_ENTITY_TYPE, concepts.name(Concept.DIABETES_SCREENING), screening -> processScreening(screening, true));
        } catch (RuntimeException e) {
            failure = e;
        }
        try {
            walker.walk(TYPE_1_CURSOR_ENTITY_TYPE, concepts.name(Concept.TYPE_1_DIABETES_SCREENING), screening -> processScreening(screening, true));
        } catch (RuntimeException e) {
            if (failure == null) failure = e;
            else failure.addSuppressed(e);
        }
        if (failure != null) throw failure;
    }

    // Whether this organisation's rows name the visit types and the screening is one, so the retry job knows whose it is.
    public boolean isDiabetesScreening(GeneralEncounter s) {
        TanuhConcepts concepts = tanuhContextProvider.getConcepts();
        return concepts.hasDiabetesScreening() && (concepts.name(Concept.DIABETES_SCREENING).equals(s.getEncounterType())
                || concepts.name(Concept.TYPE_1_DIABETES_SCREENING).equals(s.getEncounterType()));
    }

    // checkOpenErrorRecord is false only for the retry job, which owns the screenings that have one. A version the job
    // wrote has its verdict, so it is left alone; a version anyone else wrote is checked again, and its verdict replaced.
    // With the check off it is skipped; the retry job keeps such a screening waiting rather than ask.
    public ScreeningOutcome processScreening(GeneralEncounter s, boolean checkOpenErrorRecord) {
        String uuid = s.getUuid();
        Date listedAt = s.getLastModifiedDate();
        try {
            TanuhConfig config = tanuhContextProvider.get();
            TanuhConcepts concepts = tanuhContextProvider.getConcepts();
            if (!isDiabetesScreening(s) || !s.isCompleted() || Boolean.TRUE.equals(s.getVoided()))
                return skipped(uuid, "not a completed, live diabetes screening");
            if (!config.isDataQualityCheckOn())
                return skipped(uuid, "the data quality check is off");
            if (config.getAvniImplUser().equalsIgnoreCase(s.getLastModifiedBy()))
                return skipped(uuid, "last changed by the job");
            if (checkOpenErrorRecord && errorRecordRepository.findByAvniEntityTypeAndEntityId(AvniEntityType.GeneralEncounter, uuid) != null)
                return skipped(uuid, "waiting for a retry");
            Subject patient = avniSubjectRepository.getSubjectOrThrow(s.getSubjectId());
            if (Boolean.TRUE.equals(patient.getVoided()))
                return skipped(uuid, "patient deleted");

            // The registration goes first, so the rules that compare the screening with the patient find it. Neither
            // payload is logged: they carry the patient's details.
            dqsClient.submit(DqsClient.REGISTRATION, RegistrationRecord.from(s, patient, concepts));
            DqsResult quality = dqsClient.submit(DqsClient.DIABETES_SCREENING, DiabetesScreeningRecord.from(s, patient, concepts));
            DqsResult.QcVerdict qc = quality.verdict(config.getDiabetesScreeningQcFailRules());
            QcVerdicts.log(logger, WHAT, uuid, quality, qc, "diabetes_screening_qc_fail_rules");

            // Checked right before the write, so an edit synced while the service answered is not written over.
            if (ScreeningSteps.changedSince(avniEncounterRepository, uuid, listedAt)) return ScreeningSteps.changed(logger, WHAT, uuid);
            avniEncounterRepository.patch(uuid, QcVerdicts.values(qc.passed(), concepts, clock));
            logger.info(String.format("Diabetes screening %s: %s written", uuid, concepts.name(qc.passed() ? Concept.QC_PASS : Concept.QC_FAIL)));
            return ScreeningOutcome.WRITTEN;
        } catch (DqsException e) {
            return failed(uuid, TanuhErrorService.DATA_QUALITY_CALL_FAILED, e);
        } catch (Exception e) {
            return failed(uuid, TanuhErrorService.SCREENING_PROCESSING_FAILED, e);
        }
    }

    private static ScreeningOutcome skipped(String uuid, String reason) {
        return ScreeningSteps.skipped(logger, WHAT, uuid, reason);
    }

    private ScreeningOutcome failed(String uuid, String errorTypeName, Exception e) {
        return ScreeningSteps.failed(logger, tanuhErrorService, WHAT, uuid, errorTypeName, e);
    }
}
