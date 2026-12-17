package org.avni_integration_service.goonj.domain;

import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.goonj.dto.DemandDTO;
import org.avni_integration_service.goonj.dto.DemandLineDTO;
import org.avni_integration_service.util.ObjectJsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/* A Demand as the Avni subject API returns it, converted into the CreateDemandService request */
public class DemandPushRequestTest {
    private static final String DEMAND_UUID = "6f1d2b8e-0000-4000-8000-000000000001";

    private Subject demand;
    private Subject dispatchAddress;

    @BeforeEach
    public void setUp() {
        demand = new Subject();
        demand.setUuid(DEMAND_UUID);
        Map<String, Object> obs = new HashMap<>();
        obs.put("Date of engagement", "2026-11-24T18:30:00.000Z");
        obs.put("Till when is the material required", "2026-12-04T18:30:00.000Z");
        obs.put("Internal demand", "No");
        obs.put("Type of material needed", List.of("Purchase material", "Other"));
        obs.put("Type of Initiative", "CFW");
        obs.put("Type of Disaster", "Fire");
        obs.put("Target Community", List.of("Ragpickers", "Weavers"));
        obs.put("Number of people", 50.0);
        obs.put("Whether material is on an urgent basis?", "No");
        obs.put("Is Local Demand", "Yes");
        obs.put("Any Other Remark", "Created in Avni");
        obs.put("Dispatch Address", "da-uuid");
        obs.put("POC Name", "Omkarnath Sharma");
        obs.put("POC Contact Number", Map.of("phoneNumber", "9876543210", "verified", false));
        obs.put("Select a record type", List.of("General - Kit Material", "General - Non Kit Material"));
        obs.put("Material Details", "Blankets");
        obs.put("Kit Details ref", List.of(
                Map.of("Kit type", "CFW", "Kit Sub Type", "A", "Total Quantity", 10),
                Map.of("Kit type", "Marriage Kits", "Marriage Kits Subtype", "Marriage Kits-F", "Total Quantity", 2)));
        demand.setObservations(obs);

        dispatchAddress = new Subject();
        dispatchAddress.setUuid("da-uuid");
        dispatchAddress.setExternalId("a1BHF000001SFADDR");
        /* As Avni returns it: the name among the observations */
        dispatchAddress.setObservations(new HashMap<>(Map.of("First name", "Bihar - Patna - Rohit test AC - DA-4610",
                "Account  name", "Rohit test AC", "Account code", "ACC-270895")));
    }

    @Test
    public void headerFields() {
        DemandDTO dto = DemandPushRequest.from(demand, dispatchAddress);

        assertEquals(DEMAND_UUID, dto.getSourceId());
        assertEquals("Rohit test AC", dto.getNameOfAccount());
        assertEquals("ACC-270895", dto.getAccountCode());
        assertEquals("a1BHF000001SFADDR", dto.getDispatchAddressId());
        assertEquals("DA-4610", dto.getDispatchAddressName());
        assertEquals("CFW", dto.getTypeOfInitiative());
        assertEquals("Purchase material;Other", dto.getTypeOfMaterialNeeded());
        assertEquals("Ragpickers;Weavers", dto.getTargetCommunity());
        assertEquals(50, dto.getNoOfPeople());
        assertEquals("9876543210", dto.getPocContactNumber());
        /* Avni stores a date as midnight IST in UTC; Salesforce gets the IST date */
        assertEquals("2026-11-25", dto.getDateOfEngagement());
        assertEquals("2026-12-05", dto.getDateMaterialRequired());
        assertNull(dto.getReasonForUrgency());
    }

    @Test
    public void linesHaveStableSourceIds() {
        List<DemandLineDTO> lines = DemandPushRequest.from(demand, dispatchAddress).getDemandLines();

        assertEquals(3, lines.size());
        DemandLineDTO cfw = lines.get(0);
        assertEquals(DEMAND_UUID + "#CFW#A", cfw.getSourceId());
        assertEquals("Kit_Material", cfw.getRecordType());
        assertEquals("A", cfw.getKitSubType());
        assertEquals(10, cfw.getTotalQuantity());
        assertEquals("Nos", cfw.getUnit());
        assertEquals("Marriage Kits-F", lines.get(1).getKitSubType());
        DemandLineDTO nonKit = lines.get(2);
        assertEquals(DEMAND_UUID + "#Non_Kit_Material", nonKit.getSourceId());
        assertEquals("Blankets", nonKit.getNonKitMaterial());
    }

    @Test
    public void sameKitTwiceIsRejected() {
        demand.getObservations().put("Kit Details ref", List.of(
                Map.of("Kit type", "CFW", "Kit Sub Type", "A", "Total Quantity", 10),
                Map.of("Kit type", "CFW", "Kit Sub Type", "A", "Total Quantity", 5)));

        RuntimeException e = assertThrows(RuntimeException.class, () -> DemandPushRequest.from(demand, dispatchAddress));
        assertTrue(e.getMessage().contains("more than one line"));
    }

    @Test
    public void dispatchAddressMustComeFromSalesforce() {
        dispatchAddress.setExternalId(null);
        assertThrows(RuntimeException.class, () -> DemandPushRequest.from(demand, dispatchAddress));
        assertThrows(RuntimeException.class, () -> DemandPushRequest.from(demand, null));
    }

    @Test
    public void requestUsesSalesforceFieldNames() {
        String json = ObjectJsonMapper.writeValueAsString(List.of(DemandPushRequest.from(demand, dispatchAddress)));

        assertTrue(json.startsWith("[{\"SourceId\":"));
        assertTrue(json.contains("\"TypeofInitiative\":\"CFW\""));
        assertTrue(json.contains("\"DemandLines\":[{\"SourceId\":"));
        assertFalse(json.contains("ReasonForUrgency"), "unset fields are left out");
    }
}
