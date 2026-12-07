package org.avni_integration_service.tanuh.job;

import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers the last failure of each job so a run that fails the same way is logged in one line, not reported in full again.
 * Kept in memory: a restart reports the next failure in full.
 */
@Component
public class TanuhRunFailures {
    private static final int LINE_LIMIT = 300;

    private final ConcurrentHashMap<String, String> lastFailures = new ConcurrentHashMap<>();

    /** Records the failure for the slug; true when it equals the one recorded before. */
    public boolean isRepeat(String slug, Exception e) {
        String d = describe(e);
        return d.equals(lastFailures.put(slug, d));
    }

    public void clear(String slug) {
        lastFailures.remove(slug);
    }

    /** The failure and every fault suppressed under it, without the sign-in request ID that differs on each run. */
    public static String describe(Throwable e) {
        StringBuilder text = new StringBuilder(e.toString());
        for (Throwable s : e.getSuppressed()) text.append("; also: ").append(s);
        return text.toString().replaceAll("Request ID: [^;)]*", "");
    }

    public static String abbreviate(String text) {
        return text.length() <= LINE_LIMIT ? text : text.substring(0, LINE_LIMIT) + "…";
    }
}
