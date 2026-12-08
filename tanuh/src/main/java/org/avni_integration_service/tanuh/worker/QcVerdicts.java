package org.avni_integration_service.tanuh.worker;

import org.apache.log4j.Logger;
import org.avni_integration_service.tanuh.domain.TanuhConcepts;
import org.avni_integration_service.tanuh.domain.TanuhConcepts.Concept;
import org.avni_integration_service.tanuh.dqs.DqsResult;

import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

// The QC verdict as both workers write it to a screening, and the log line that says why it passed or failed.
final class QcVerdicts {
    // The check time is a true instant, so it is written in UTC.
    private static final DateTimeFormatter CHECK_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private QcVerdicts() {
    }

    // QC Status and QC check time. The check time changes on every write: the server ignores a write that changes
    // nothing, which would leave the screening's last editor as it was.
    static Map<String, Object> values(boolean passed, TanuhConcepts concepts, Clock clock) {
        Map<String, Object> values = new HashMap<>();
        values.put(concepts.name(Concept.QC_STATUS), concepts.name(passed ? Concept.QC_PASS : Concept.QC_FAIL));
        values.put(concepts.name(Concept.QC_CHECK_TIME), CHECK_TIME.format(clock.instant()));
        return values;
    }

    // Whether a screening passes is decided here, from the rule outcomes the service returned: see DqsResult.passed.
    static void log(Logger logger, String what, String uuid, DqsResult quality, DqsResult.QcVerdict qc, String setting) {
        if (!quality.scored()) {
            logger.info(String.format("%s %s failed QC: the data quality service could not read it: %s", what, uuid, quality.violations()));
            return;
        }
        // A listed rule the service did not run can never fail a screening, so the setting is not doing what it says.
        if (!qc.unreported().isEmpty())
            logger.warn(String.format("%s %s: %s lists %s, which the data quality service gave no outcome for: the id is misspelt, or the tenant's rules no longer run it", what, uuid, setting, qc.unreported()));
        if (!qc.passed())
            logger.info(String.format("%s %s failed QC on %s; all failed rules %s, violations %s", what, uuid, qc.failingQc(), qc.failed(), quality.violations()));
        else if (!qc.failed().isEmpty())
            logger.info(String.format("%s %s passed QC; failed rules not in %s: %s", what, uuid, setting, qc.failed()));
    }
}
