package org.avni_integration_service.goonj.worker.goonj;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class DemandEventWorkerTest {

    @Test
    public void demandsCreatedFromAvniAreRecognised() {
        assertTrue(DemandEventWorker.isCreatedFromAvni(Map.of("IsCreatedFromAvni", true)));
        assertTrue(DemandEventWorker.isCreatedFromAvni(Map.of("IsCreatedFromAvni", "true")));
        assertFalse(DemandEventWorker.isCreatedFromAvni(Map.of("IsCreatedFromAvni", false)));
        assertFalse(DemandEventWorker.isCreatedFromAvni(Map.of("DemandId", "a1C")));
    }
}
