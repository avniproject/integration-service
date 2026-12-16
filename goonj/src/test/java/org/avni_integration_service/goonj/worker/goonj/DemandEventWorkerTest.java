package org.avni_integration_service.goonj.worker.goonj;

import org.avni_integration_service.goonj.domain.Demand;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class DemandEventWorkerTest {

    @Test
    public void demandsCreatedFromAvniAreRecognised() {
        assertTrue(DemandEventWorker.isCreatedFromAvni(Map.of("IsCreatedFromAvni", true)));
        assertTrue(DemandEventWorker.isCreatedFromAvni(Map.of("IsCreatedFromAvni", "true")));
        assertFalse(DemandEventWorker.isCreatedFromAvni(Map.of("IsCreatedFromAvni", false)));
        assertFalse(DemandEventWorker.isCreatedFromAvni(Map.of("DemandId", "a1C")));
    }

    @Test
    public void linkSetsOnlyTheSalesforceFields() {
        Map<String, Object> response = new HashMap<>(Map.of(
                "DemandId", "a1CHF00000Be8Up2AJ", "DemandName", "2026/ACC-260450/ODI/1503",
                "AccountId", "001S3000009KwXQIA0", "DemandStatus", "Open",
                "IsCreatedFromAvni", true, "SourceId", "6de68119-a92f-4bd9-a566-46f86c23acfc",
                "TypeofInitiative", "CFW"));
        response.put("DispatchStatus", null);

        Map<String, Object> body = Demand.from(response).avniDemandLink();

        assertEquals(Set.of("External ID", "First name", "observations"), body.keySet());
        assertEquals("a1CHF00000Be8Up2AJ", body.get("External ID"));
        assertEquals("2026/ACC-260450/ODI/1503", body.get("First name"));
        Map<String, Object> observations = (Map<String, Object>) body.get("observations");
        assertEquals(Set.of("DemandId", "AccountId", "Demand Status", "Dispatch Status"), observations.keySet());
        assertEquals("a1CHF00000Be8Up2AJ", observations.get("DemandId"));
        assertEquals("Open", observations.get("Demand Status"));
        assertNull(observations.get("Dispatch Status"));
    }
}
