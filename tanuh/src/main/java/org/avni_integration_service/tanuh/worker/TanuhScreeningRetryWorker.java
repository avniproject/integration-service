package org.avni_integration_service.tanuh.worker;

import org.apache.log4j.Logger;
import org.avni_integration_service.avni.domain.GeneralEncounter;
import org.avni_integration_service.avni.repository.AvniEncounterRepository;
import org.avni_integration_service.avni.worker.ErrorRecordWorker;
import org.avni_integration_service.integration_data.domain.AvniEntityType;
import org.avni_integration_service.integration_data.domain.error.ErrorRecord;
import org.avni_integration_service.integration_data.domain.error.ErrorTypeFollowUpStep;
import org.avni_integration_service.integration_data.repository.ErrorRecordRepository;
import org.avni_integration_service.tanuh.config.TanuhContextProvider;
import org.avni_integration_service.tanuh.domain.TanuhConcepts.Concept;
import org.avni_integration_service.tanuh.service.TanuhErrorService;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;

import java.util.Date;
import java.util.List;

// Retries every screening waiting in an error record, oral, breast cancer or diabetes, as the screening is now, until it is
// checked or no longer needs checking. The main job leaves a screening alone while its record is open, so this is the
// only path that checks it.
@Component
public class TanuhScreeningRetryWorker implements ErrorRecordWorker {
    private static final Logger logger = Logger.getLogger(TanuhScreeningRetryWorker.class);

    private final ErrorRecordRepository errorRecordRepository;
    private final AvniEncounterRepository avniEncounterRepository;
    private final OralScreeningWorker oralScreeningWorker;
    private final BreastCancerScreeningWorker breastCancerScreeningWorker;
    private final DiabetesScreeningWorker diabetesScreeningWorker;
    private final TanuhErrorService tanuhErrorService;
    private final TanuhContextProvider tanuhContextProvider;

    public TanuhScreeningRetryWorker(ErrorRecordRepository errorRecordRepository, AvniEncounterRepository avniEncounterRepository,
                                     OralScreeningWorker oralScreeningWorker, BreastCancerScreeningWorker breastCancerScreeningWorker,
                                     DiabetesScreeningWorker diabetesScreeningWorker, TanuhErrorService tanuhErrorService,
                                     TanuhContextProvider tanuhContextProvider) {
        this.errorRecordRepository = errorRecordRepository;
        this.avniEncounterRepository = avniEncounterRepository;
        this.oralScreeningWorker = oralScreeningWorker;
        this.breastCancerScreeningWorker = breastCancerScreeningWorker;
        this.diabetesScreeningWorker = diabetesScreeningWorker;
        this.tanuhErrorService = tanuhErrorService;
        this.tanuhContextProvider = tanuhContextProvider;
    }

    // True when no retry in the run failed. A failed retry keeps its record, with a fresh log, for the next run.
    public boolean processWaiting() {
        List<ErrorRecord> waiting = errorRecordRepository.getProcessableErrorRecords();
        if (waiting.isEmpty()) return true;
        confirmAvniAnswers();
        boolean noneFailed = true;
        for (ErrorRecord errorRecord : waiting) {
            if (errorRecord.hasThisAsLastErrorTypeFollowUpStep(ErrorTypeFollowUpStep.Terminal)) continue;
            noneFailed &= retry(errorRecord);
        }
        return noneFailed;
    }

    @Override
    public void processError(String entityUuid) {
        ErrorRecord errorRecord = errorRecordRepository.findByAvniEntityTypeAndEntityId(AvniEntityType.GeneralEncounter, entityUuid);
        if (errorRecord == null) return;
        confirmAvniAnswers();
        if (!retry(errorRecord))
            throw new IllegalStateException(String.format("Screening %s is still waiting: its retry failed", entityUuid));
    }

    private boolean retry(ErrorRecord errorRecord) {
        String uuid = errorRecord.getEntityId();
        GeneralEncounter screening;
        try {
            screening = avniEncounterRepository.getGeneralEncounter(uuid);
        } catch (HttpClientErrorException.NotFound e) {
            // Trusted only because the run's first call succeeded, so the address and the sign-in are good.
            logger.warn(String.format("Screening %s is not on the server any more", uuid));
            return settle(errorRecord, "no longer on the server");
        } catch (RuntimeException e) {
            logger.error(String.format("Screening %s could not be read for its retry", uuid), e);
            tanuhErrorService.errorOccurred(uuid, TanuhErrorService.SCREENING_PROCESSING_FAILED, String.format("%s: %s", e.getClass().getSimpleName(), e.getMessage()));
            return false;
        }
        if (Boolean.TRUE.equals(screening.getVoided())) return settle(errorRecord, "deleted");
        if (breastCancerScreeningWorker.isBreastCancerScreening(screening)) return retryBreastCancerScreening(errorRecord, screening);
        if (diabetesScreeningWorker.isDiabetesScreening(screening)) return retryDiabetesScreening(errorRecord, screening);
        // No visit type the organisation's rows name, as when a row was renamed or the breast cancer or diabetes screening rows
        // were dropped while it waited. Retrying it as an Oral Screening would skip it and drop the record unchecked, so it keeps
        // waiting, and the failed retry turns the check red until the rows are put right.
        if (!tanuhContextProvider.getConcepts().name(Concept.ORAL_SCREENING).equals(screening.getEncounterType())) {
            logger.warn(String.format("Screening %s is a %s, which none of the organisation's mapping rows names: it keeps waiting until they do",
                    uuid, screening.getEncounterType()));
            return false;
        }
        boolean jobWroteLast = tanuhContextProvider.get().getAvniImplUser().equalsIgnoreCase(screening.getLastModifiedBy());
        // The job wrote it last, so its verdict stands and it is not checked a second time. It is handed over if it
        // still waits to be, and settled if not, whatever the record's newest reason: after a failed send and then a
        // failed read, the main job has moved past it and never lists it again, so this is its only way to be sent.
        // A worker's edit since makes it a new version, which is checked in full below. So is one sent while the data
        // quality service was down, which owes its check (Fathima for Tanuh, 15 Dec 2026, PE-375), whoever wrote it
        // last: Tanuh's result usually lands before this retry, and its write must not settle a check still owed.
        boolean handOverOnly = jobWroteLast && !oralScreeningWorker.owesQualityCheck(screening);
        ScreeningOutcome outcome = handOverOnly ? oralScreeningWorker.handOverAgain(screening) : oralScreeningWorker.processScreening(screening, false);
        // With the check off, one that owes its check after an outage is handed over if it still waits to be, and keeps
        // waiting, as a breast cancer screening does: the main job has moved past it, so settling it would leave it
        // unchecked once the check is back on (code review, 17 Dec 2026, PE-375). Only a record of the outage waits:
        // with the check off no screening has a verdict, so a send that failed then is settled as before.
        if (!tanuhContextProvider.get().isDataQualityCheckOn() && owesCheckFromAnOutage(errorRecord, screening)) {
            if (outcome == ScreeningOutcome.FAILED) return false;
            logger.info(String.format("Screening %s keeps waiting for the quality check it owes: the data quality check is off", uuid));
            return true;
        }
        return handOverOnly ? settleBy(outcome, errorRecord, "handed over", "not waiting to be handed over")
                : settleBy(outcome, errorRecord, "checked", "no longer needs checking");
    }

    // The record holds a data quality outage, as one log per reason is kept, and the screening still has no verdict.
    private boolean owesCheckFromAnOutage(ErrorRecord errorRecord, GeneralEncounter screening) {
        return screening.getObservation(tanuhContextProvider.getConcepts().name(Concept.QC_STATUS)) == null
                && errorRecord.getErrorRecordLogs().stream()
                .anyMatch(log -> TanuhErrorService.DATA_QUALITY_CALL_FAILED.equals(log.getErrorType().getName()));
    }

    // A breast cancer screening has no hand-over: a version the job wrote carries its verdict, so it is settled as such, and
    // any other is checked again. With the data quality check off it keeps waiting: the main job's read position has
    // moved past it, so dropping its record would leave it unchecked once the check is back on.
    private boolean retryBreastCancerScreening(ErrorRecord errorRecord, GeneralEncounter screening) {
        if (!tanuhContextProvider.get().isDataQualityCheckOn()) {
            logger.info(String.format("Breast cancer screening %s keeps waiting: the data quality check is off", screening.getUuid()));
            return true;
        }
        return settleBy(breastCancerScreeningWorker.processScreening(screening, false), errorRecord, "checked", "no longer needs checking");
    }

    // The same for a diabetes screening, of either form.
    private boolean retryDiabetesScreening(ErrorRecord errorRecord, GeneralEncounter screening) {
        if (!tanuhContextProvider.get().isDataQualityCheckOn()) {
            logger.info(String.format("Diabetes screening %s keeps waiting: the data quality check is off", screening.getUuid()));
            return true;
        }
        return settleBy(diabetesScreeningWorker.processScreening(screening, false), errorRecord, "checked", "no longer needs checking");
    }

    // True unless the retry failed. A screening that changed while being retried had nothing written: it keeps waiting
    // and the newer version is retried next run. On a failure the error service has refreshed the record's log.
    private boolean settleBy(ScreeningOutcome outcome, ErrorRecord errorRecord, String writtenWhy, String skippedWhy) {
        return switch (outcome) {
            case WRITTEN -> settle(errorRecord, writtenWhy);
            case SKIPPED -> settle(errorRecord, skippedWhy);
            case CHANGED -> true;
            case FAILED -> false;
        };
    }

    // Sign-in happens on the run's first call, and the client passes a 404 through unchanged. A wrong address, or a
    // proxy answering 404, would otherwise read as "screening gone" and drop every waiting record behind a green
    // check. This call lists nothing and must succeed before any record is touched; its failure fails the run.
    private void confirmAvniAnswers() {
        avniEncounterRepository.getGeneralEncounters(new Date(), tanuhContextProvider.getConcepts().name(Concept.ORAL_SCREENING), 1);
    }

    private boolean settle(ErrorRecord errorRecord, String why) {
        errorRecordRepository.delete(errorRecord);
        logger.info(String.format("Screening %s stopped waiting: %s", errorRecord.getEntityId(), why));
        return true;
    }
}
