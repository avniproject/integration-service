package org.avni_integration_service.goonj.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.goonj.config.GoonjConfig;
import org.avni_integration_service.goonj.config.GoonjContextProvider;
import org.avni_integration_service.goonj.dto.DispatchAddressResponseDTO;
import org.avni_integration_service.goonj.repository.DispatchAddressRepository;
import org.avni_integration_service.goonj.service.DispatchAddressService;
import org.avni_integration_service.integration_data.context.ContextIntegrationSystem;
import org.avni_integration_service.integration_data.domain.MappingMetaData;
import org.avni_integration_service.integration_data.repository.MappingMetaDataRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.avni_integration_service.goonj.config.GoonjMappingDbConstants.MappingGroup_DispatchAddress;
import static org.avni_integration_service.goonj.config.GoonjMappingDbConstants.MappingType_Obs;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/* Runs real getDispatchAddresses records through the Salesforce -> Avni conversion */
public class DispatchAddressTest {
    /* Same rows as V2_4_11__GoonjDispatchAddressPull.sql */
    private static final Map<String, String> MIGRATION_MAPPINGS = Map.of(
            "AccountName", "Account  name",
            "AccountCode", "Account code",
            "Block", "Block",
            "OtherBlock", "Other Block",
            "Village", "Village",
            "OtherVillage", "Other Village",
            "TolaMohalla", "Tola / Mohalla",
            "City", "City",
            "Street", "Street",
            "PostalCode", "Postal Code");

    private MappingMetaDataRepository mappingMetaDataRepository;
    private DispatchAddressService dispatchAddressService;
    private HashMap<String, Object>[] records;

    @BeforeEach
    public void setUp() throws Exception {
        try (InputStream json = getClass().getResourceAsStream("/dispatch-address/getDispatchAddresses-sample.json")) {
            records = new ObjectMapper().readValue(json, DispatchAddressResponseDTO.class).getDispatchAddresses();
        }

        mappingMetaDataRepository = mock(MappingMetaDataRepository.class);
        when(mappingMetaDataRepository.getAvniMappingIfPresent(eq(MappingGroup_DispatchAddress), eq(MappingType_Obs), anyString(), anyInt()))
                .thenAnswer(invocation -> {
                    String avniValue = MIGRATION_MAPPINGS.get(invocation.<String>getArgument(2));
                    if (avniValue == null) return null;
                    MappingMetaData mapping = new MappingMetaData();
                    mapping.setAvniValue(avniValue);
                    return mapping;
                });

        ContextIntegrationSystem integrationSystem = mock(ContextIntegrationSystem.class);
        GoonjConfig goonjConfig = mock(GoonjConfig.class);
        when(goonjConfig.getIntegrationSystem()).thenReturn(integrationSystem);
        GoonjContextProvider goonjContextProvider = mock(GoonjContextProvider.class);
        when(goonjContextProvider.get()).thenReturn(goonjConfig);

        dispatchAddressService = new DispatchAddressService(mock(DispatchAddressRepository.class), mappingMetaDataRepository, goonjContextProvider);
    }

    @Test
    public void sampleHasThreeAddresses() {
        assertEquals(3, records.length);
    }

    @Test
    public void coreFieldsGoToTheSubject() {
        Subject subject = DispatchAddress.from(records[0]).subjectWithoutObservations();

        assertEquals("Dispatch Address", subject.get(Subject.SubjectTypeFieldName));
        assertEquals("a1aS3000000I5ajIAC", subject.getExternalId());
        assertEquals("SOCIAL DEVELOPMENT SOCIETY - Udulibeda - Mathili - Malkangiri - DA-4592", subject.get(Subject.FirstNameFieldName));
        assertEquals(Map.of("State", "Odisha", "District", "Malkangiri"), subject.getAddressMap());
        assertNotNull(subject.getRegistrationDate());
        assertFalse(subject.getVoided());
    }

    @Test
    public void nameLeavesOutBlankPartsAndEndsWithTheSalesforceName() {
        HashMap<String, Object> record = new HashMap<>(records[0]);
        record.put("Village", null);
        record.put("Block", " ");

        Subject subject = DispatchAddress.from(record).subjectWithoutObservations();

        assertEquals("SOCIAL DEVELOPMENT SOCIETY - Malkangiri - DA-4592", subject.get(Subject.FirstNameFieldName));
        assertEquals("DA-4592", DispatchAddress.salesforceAddressName((String) subject.get(Subject.FirstNameFieldName)));
        assertEquals("DA-4592", DispatchAddress.salesforceAddressName("DA-4592"));
    }

    @Test
    public void everyOtherFieldIsMappedToAConcept() {
        for (HashMap<String, Object> record : records) {
            Subject subject = toSubject(record);

            Map<String, Object> observations = subject.getObservations();
            assertEquals(MIGRATION_MAPPINGS.size(), observations.size(), "address " + record.get("AddressName"));
            MIGRATION_MAPPINGS.forEach((sfField, concept) -> assertEquals(record.get(sfField), observations.get(concept)));
        }
    }

    @Test
    public void accountNameAndCodeAreStored() {
        Subject subject = toSubject(records[0]);

        assertEquals("SOCIAL DEVELOPMENT SOCIETY", subject.getObservation("Account  name"));
        assertEquals("ACC-260450", subject.getObservation("Account code"));
    }

    @Test
    public void ignoredAndCoreFieldsAreNeverLookedUp() {
        toSubject(records[0]);

        for (String field : List.of("AccountId", "SelectedState", "Country", "AddressId", "AddressName", "State", "District", "CreatedDate", "LastUpdatedDateTime"))
            verify(mappingMetaDataRepository, never()).getAvniMappingIfPresent(anyString(), anyString(), eq(field), anyInt());
    }

    @Test
    public void addressWithoutDistrictFails() {
        HashMap<String, Object> record = new HashMap<>(records[0]);
        record.put("District", null);

        assertThrows(RuntimeException.class, () -> DispatchAddress.from(record).subjectWithoutObservations());
    }

    private Subject toSubject(HashMap<String, Object> record) {
        DispatchAddress dispatchAddress = DispatchAddress.from(record);
        Subject subject = dispatchAddress.subjectWithoutObservations();
        dispatchAddressService.populateObservations(subject, dispatchAddress);
        return subject;
    }
}
