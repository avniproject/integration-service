package org.avni_integration_service.tanuh.job;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers the last failure of each job. A failure repeated within 6 hours of its full report is logged in one line;
 * after 6 hours it is reported in full again. Kept in memory, so a restart reports the next failure in full.
 */
@Component
public class TanuhRunFailures {
    static final Duration REPORT_AGAIN_AFTER = Duration.ofHours(6);
    private static final int LINE_LIMIT = 300;
    private static final int CAUSE_DEPTH_LIMIT = 10;

    private record Reported(String description, Instant at) {
    }

    private final Clock clock;
    private final ConcurrentHashMap<String, Reported> lastReports = new ConcurrentHashMap<>();

    public TanuhRunFailures() {
        this(Clock.systemUTC());
    }

    TanuhRunFailures(Clock clock) {
        this.clock = clock;
    }

    /**
     * Empty when this failure must be reported in full now, and recorded as such. Otherwise the time of the full report
     * it repeats, which stays the time of that report.
     */
    public Optional<Instant> reportedInFullAt(String slug, Throwable e) {
        String description = describe(e);
        Instant now = clock.instant();
        Reported[] repeated = new Reported[1];
        lastReports.compute(slug, (k, last) -> {
            if (last != null && last.description().equals(description)
                    && Duration.between(last.at(), now).compareTo(REPORT_AGAIN_AFTER) < 0) {
                repeated[0] = last;
                return last;
            }
            return new Reported(description, now);
        });
        return Optional.ofNullable(repeated[0]).map(Reported::at);
    }

    public void clear(String slug) {
        lastReports.remove(slug);
    }

    /** The failure, every fault suppressed under it and its causes, without the sign-in request ID that differs on each run. */
    public static String describe(Throwable e) {
        StringBuilder text = new StringBuilder(e.toString());
        for (Throwable s : e.getSuppressed()) text.append("; also: ").append(s);
        Throwable cause = e.getCause();
        for (int depth = 0; cause != null && depth < CAUSE_DEPTH_LIMIT; depth++) {
            text.append("; caused by: ").append(cause);
            Throwable next = cause.getCause();
            if (next == cause) break;
            cause = next;
        }
        return text.toString().replaceAll("Request ID: [^;)]*", "");
    }

    public static String abbreviate(String text) {
        return text.length() <= LINE_LIMIT ? text : text.substring(0, LINE_LIMIT) + "...";
    }
}
