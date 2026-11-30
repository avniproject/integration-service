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
import org.avni_integration_service.tanuh.dqs.BreastCancerScreeningRecord;
import org.avni_integration_service.tanuh.dqs.DqsClient;
import org.avni_integration_service.tanuh.dqs.DqsException;
import org.avni_integration_service.tanuh.dqs.DqsResult;
import org.avni_integration_service.tanuh.dqs.RegistrationRecord;
import org.avni_integration_service.tanuh.service.TanuhErrorService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Date;

// Each new or edited Breast Cancer Screening goes to the data quality service as a breast_cancer_screening record, and
// the QC verdict is written back to it. Nothing goes to Tanuh's model. The screening is a plain encounter, listed from
// /api/encounters like the Oral Screening. Only an organisation whose mapping rows name the visit type has its breast
// cancer screenings read, and only while the data quality check is on: with it off there is nothing to do, and the
// cursor stays where it is, so turning the check on sends the screenings made meanwhile.
@Component
public class BreastCancerScreeningWorker {
    public static final String CURSOR_ENTITY_TYPE = "TanuhBreastCancerScreening";
    private static final Logger logger = Logger.getLogger(BreastCancerScreeningWorker.class);
    private static final String WHAT = "Breast cancer screening";

    private final AvniEncounterRepository avniEncounterRepository;
    private final AvniSubjectRepository avniSubjectRepository;
    private final DqsClient dqsClient;
    private final TanuhErrorService tanuhErrorService;
    private final ErrorRecordRepository errorRecordRepository;
    private final TanuhContextProvider tanuhContextProvider;
    private final Clock clock;
    private final EncounterCursorWalker walker;

    @Autowired
    public BreastCancerScreeningWorker(AvniEncounterRepository avniEncounterRepository, AvniSubjectRepository avniSubjectRepository,
                                 DqsClient dqsClient, TanuhErrorService tanuhErrorService, ErrorRecordRepository errorRecordRepository,
                                 IntegratingEntityStatusRepository integratingEntityStatusRepository,
                                 TanuhContextProvider tanuhContextProvider) {
        this(avniEncounterRepository, avniSubjectRepository, dqsClient, tanuhErrorService, errorRecordRepository,
                integratingEntityStatusRepository, tanuhContextProvider, Clock.systemUTC(), EncounterCursorWalker.PAGE_SIZE);
    }

    BreastCancerScreeningWorker(AvniEncounterRepository avniEncounterRepository, AvniSubjectRepository avniSubjectRepository,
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

    // Oldest first from the organisation's cursor, which its setup script creates with the breast cancer screening rows.
    public void processNew() {
        TanuhConcepts concepts = tanuhContextProvider.getConcepts();
        if (!concepts.hasBreastCancerScreening()) return;
        if (!tanuhContextProvider.get().isDataQualityCheckOn()) {
            logger.info("The data quality check is off: breast cancer screenings are not read");
            return;
        }
        walker.walk(CURSOR_ENTITY_TYPE, concepts.name(Concept.BREAST_CANCER_SCREENING), screening -> processScreening(screening, true));
    }

    // Whether this organisation's rows name the visit type and the screening is one, so the retry job knows whose it is.
    public boolean isBreastCancerScreening(GeneralEncounter s) {
        TanuhConcepts concepts = tanuhContextProvider.getConcepts();
        return concepts.hasBreastCancerScreening() && concepts.name(Concept.BREAST_CANCER_SCREENING).equals(s.getEncounterType());
    }

    // checkOpenErrorRecord is false only for the retry job, which owns the screenings that have one. A version the job
    // wrote has its verdict, so it is left alone; a version anyone else wrote is checked again, and its verdict replaced.
    // With the check off it is skipped; the retry job keeps such a screening waiting rather than ask (see its retryBreastCancerScreening).
    public ScreeningOutcome processScreening(GeneralEncounter s, boolean checkOpenErrorRecord) {
        String uuid = s.getUuid();
        Date listedAt = s.getLastModifiedDate();
        try {
            TanuhConfig config = tanuhContextProvider.get();
            TanuhConcepts concepts = tanuhContextProvider.getConcepts();
            if (!isBreastCancerScreening(s) || !s.isCompleted() || Boolean.TRUE.equals(s.getVoided()))
                return skipped(uuid, "not a completed, live Breast Cancer Screening");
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
            DqsResult quality = dqsClient.submit(DqsClient.BREAST_CANCER_SCREENING, BreastCancerScreeningRecord.from(s, patient, concepts));
            DqsResult.QcVerdict qc = quality.verdict(config.getBreastCancerScreeningQcFailRules());
            QcVerdicts.log(logger, WHAT, uuid, quality, qc, "breast_cancer_screening_qc_fail_rules");

            // Checked right before the write, so an edit synced while the service answered is not written over.
            if (ScreeningSteps.changedSince(avniEncounterRepository, uuid, listedAt)) return ScreeningSteps.changed(logger, WHAT, uuid);
            avniEncounterRepository.patch(uuid, QcVerdicts.values(qc.passed(), concepts, clock));
            logger.info(String.format("Breast cancer screening %s: %s written", uuid, concepts.name(qc.passed() ? Concept.QC_PASS : Concept.QC_FAIL)));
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
