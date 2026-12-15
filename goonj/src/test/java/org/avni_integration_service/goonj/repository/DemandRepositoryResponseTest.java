package org.avni_integration_service.goonj.repository;

import org.avni_integration_service.goonj.exceptions.GoonjAvniRestException;
import org.avni_integration_service.util.ObjectJsonMapper;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/* CreateDemandService responses captured from the patialv1 sandbox on 3 Dec 2026. All came with HTTP 200 */
public class DemandRepositoryResponseTest {

    private static HashMap<String, Object>[] parse(String json) {
        return ObjectJsonMapper.readValue(json, HashMap[].class);
    }

    @Test
    public void success() {
        HashMap<String, Object>[] response = parse("[{\"StatusCode\":200,\"Record\":{\"SourceId\":\"AVNI-TEST-NK-001\"," +
                "\"DemandName\":\"2026/ACC-270895/BHR/1500\",\"DemandLines\":[{\"StatusCode\":200,\"SourceId\":\"AVNI-TEST-NK-001-L1\"," +
                "\"error\":null,\"DemandLineItemId\":\"a1FHF0000008QYP2A2\"}],\"DemandId\":\"a1CHF00000BP6jp2AD\"},\"error\":null}]");

        assertDoesNotThrow(() -> DemandRepository.checkResponse(response, List.of()));
    }

    @Test
    public void rejectedValue() {
        HashMap<String, Object>[] response = parse("[{\"StatusCode\":400,\"Record\":null," +
                "\"error\":\"Failed to upsert demand: Disaster Type: bad value for restricted picklist field: Volcano Test\"}]");

        GoonjAvniRestException e = assertThrows(GoonjAvniRestException.class, () -> DemandRepository.checkResponse(response, List.of()));
        assertTrue(e.getMessage().contains("bad value for restricted picklist"));
    }

    @Test
    public void assignedDemandIsRejectedWithTheMessageTheErrorTypeMatches() {
        HashMap<String, Object>[] response = parse("[{\"StatusCode\":400,\"Record\":{\"SourceId\":\"AVNI-TEST-NK-001\"," +
                "\"DemandName\":\"2026/ACC-270895/BHR/1500\",\"DemandLines\":null,\"DemandId\":\"a1CHF00000BP6jp2AD\"}," +
                "\"error\":\"Demand cannot be edited as its Demand Assignment already has a Processing Center assigned.\"}]");

        GoonjAvniRestException e = assertThrows(GoonjAvniRestException.class, () -> DemandRepository.checkResponse(response, List.of()));
        /* Same text as the DemandAssignedInSalesforce error type in V2_4_12__GoonjAvniDemandPush.sql */
        assertTrue(e.getMessage().contains("Demand cannot be edited as its Demand Assignment already has a Processing Center assigned"));
    }

    @Test
    public void failedLineFailsTheDemand() {
        HashMap<String, Object>[] response = parse("[{\"StatusCode\":200,\"Record\":{\"SourceId\":\"D1\",\"DemandName\":\"X\"," +
                "\"DemandLines\":[{\"StatusCode\":400,\"SourceId\":\"D1#CFW#Z\",\"error\":\"Kit Sub Type: bad value\"}],\"DemandId\":\"a1C\"}," +
                "\"error\":null}]");

        GoonjAvniRestException e = assertThrows(GoonjAvniRestException.class, () -> DemandRepository.checkResponse(response, List.of()));
        assertEquals("Line D1#CFW#Z: Kit Sub Type: bad value", e.getMessage());
    }
}
