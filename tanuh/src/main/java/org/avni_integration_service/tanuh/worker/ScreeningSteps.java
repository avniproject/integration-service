package org.avni_integration_service.tanuh.worker;

import org.apache.log4j.Logger;
import org.avni_integration_service.avni.repository.AvniEncounterRepository;
import org.avni_integration_service.tanuh.service.TanuhErrorService;

import java.util.Date;

// The steps both workers end a screening with, kept in one place so the oral and the breast cancer screening check behave alike. what is
// how the log names the screening: "Screening" for an Oral Screening, "Breast cancer screening" for a breast cancer screening one.
final class ScreeningSteps {
    private ScreeningSteps() {
    }

    // A PATCH merges onto the visit as it is now. If a worker's edit synced after the listing, the verdict on the
    // listed copy would be written over it, and the job's own write would then hide the edit for good.
    static boolean changedSince(AvniEncounterRepository avniEncounterRepository, String uuid, Date listedAt) {
        return !listedAt.equals(avniEncounterRepository.getGeneralEncounter(uuid).getLastModifiedDate());
    }

    static ScreeningOutcome changed(Logger logger, String what, String uuid) {
        logger.info(String.format("%s %s changed while it was being checked: nothing written, the newer version is read next", what, uuid));
        return ScreeningOutcome.CHANGED;
    }

    static ScreeningOutcome skipped(Logger logger, String what, String uuid, String reason) {
        logger.debug(String.format("%s %s skipped: %s", what, uuid, reason));
        return ScreeningOutcome.SKIPPED;
    }

    static ScreeningOutcome failed(Logger logger, TanuhErrorService tanuhErrorService, String what, String uuid, String errorTypeName, Exception e) {
        logger.error(String.format("%s %s waits for a retry: %s", what, uuid, errorTypeName), e);
        tanuhErrorService.errorOccurred(uuid, errorTypeName, String.format("%s: %s", e.getClass().getSimpleName(), e.getMessage()));
        return ScreeningOutcome.FAILED;
    }
}
