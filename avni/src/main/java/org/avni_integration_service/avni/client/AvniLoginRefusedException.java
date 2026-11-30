package org.avni_integration_service.avni.client;

// Avni refused a call even after the client signed in again, so every call the job makes next will be refused too.
// A job stops its run on this instead of moving to its next record.
public class AvniLoginRefusedException extends RuntimeException {
    public AvniLoginRefusedException(String message, Throwable cause) {
        super(message, cause);
    }

    public static boolean isCauseOf(Throwable t) {
        for (Throwable cause = t; cause != null; cause = cause.getCause())
            if (cause instanceof AvniLoginRefusedException) return true;
        return false;
    }
}
