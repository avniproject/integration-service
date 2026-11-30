package org.avni_integration_service.tanuh.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

public class PhotoAddressesTest {
    @Test
    public void anUploadedFileInAnyStorageIsAnAddress() {
        for (String uploaded : new String[]{
                "https://s3.ap-south-1.amazonaws.com/prod-user-media/tanuh_uat/a.jpg",
                "https://prod-user-media.s3.amazonaws.com/tanuh_uat/a.jpg",
                "https://minio.example.org/avni-user-media/tanuh/a.jpg",
                "http://localhost:9000/avni-user-media/tanuh/a.jpg",
                "http://minio_server:9000/avni-user-media/tanuh/a.jpg",
                " https://s3.ap-south-1.amazonaws.com/prod-user-media/tanuh_uat/a.jpg?X-Amz-Signature=x "})
            assertTrue(PhotoAddresses.parse(uploaded).isPresent(), uploaded);
    }

    // What a phone leaves when its upload did not finish, and other answers no service can fetch.
    @Test
    public void aBareNameOrPathIsNotAnAddress() {
        for (String bare : new String[]{"0f3c2b1a-9d8e-4c7b-a6f5-e4d3c2b1a090.jpg", "tanuh_uat/a.jpg", "/tanuh_uat/a.jpg",
                "file:///storage/emulated/0/a.jpg", "s3://prod-user-media/tanuh_uat/a.jpg", "https://s3.ap-south-1.amazonaws.com/",
                "https://minio.example.org/avni/", "https:///a.jpg", "", " ", "not a link at all"})
            assertTrue(PhotoAddresses.parse(bare).isEmpty(), bare);
        assertTrue(PhotoAddresses.parse(null).isEmpty());
    }

    @Test
    public void aHostWithAnUnderscoreIsReadFromTheAuthority() {
        assertEquals("minio_server", PhotoAddresses.parse("http://user@minio_server:9000/b/a.jpg").orElseThrow().host());
    }

    @Test
    public void theFirstPhotoNotUploadedIsCountedFromOne() {
        String uploaded = "https://s3.ap-south-1.amazonaws.com/prod-user-media/tanuh_uat/a.jpg";
        assertEquals(OptionalInt.of(2), PhotoAddresses.firstNotUploaded(List.of(uploaded, "b.jpg", "c.jpg")));
        assertEquals(OptionalInt.empty(), PhotoAddresses.firstNotUploaded(List.of(uploaded, uploaded)));
        assertEquals(OptionalInt.empty(), PhotoAddresses.firstNotUploaded(List.of()));
    }
}
