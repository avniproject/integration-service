package org.avni_integration_service.tanuh.service;

// A photo's answer is not the full address of a stored file, such as the bare file name ("<uuid>.jpg") a phone leaves
// when its upload did not finish. Avni cannot sign it and the data quality service cannot fetch it.
public class PhotoNotUploadedException extends RuntimeException {
    public PhotoNotUploadedException(String message) {
        super(message);
    }
}
