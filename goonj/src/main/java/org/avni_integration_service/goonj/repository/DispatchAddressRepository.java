package org.avni_integration_service.goonj.repository;

import org.avni_integration_service.avni.client.AvniHttpClient;
import org.avni_integration_service.avni.domain.GeneralEncounter;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.goonj.GoonjEntityType;
import org.avni_integration_service.goonj.config.GoonjContextProvider;
import org.avni_integration_service.goonj.dto.DispatchAddressResponseDTO;
import org.avni_integration_service.integration_data.repository.IntegratingEntityStatusRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestTemplate;

import java.util.*;

@Component("DispatchAddressRepository")
public class DispatchAddressRepository extends GoonjBaseRepository {

    public static final String GET_DISPATCH_ADDRESSES_PATH = "DispatchAddressService/getDispatchAddresses";
    public static final String FILTER_BY_DATE_TIME_PARAM = "dateTimestamp";
    public static final String FILTER_BY_ADDRESS_ID = "addressId";

    @Autowired
    public DispatchAddressRepository(IntegratingEntityStatusRepository integratingEntityStatusRepository, @Qualifier("GoonjRestTemplate") RestTemplate restTemplate, AvniHttpClient avniHttpClient, GoonjContextProvider goonjContextProvider) {
        super(integratingEntityStatusRepository, restTemplate, GoonjEntityType.DispatchAddress.name(), avniHttpClient, goonjContextProvider);
    }

    @Override
    public HashMap<String, Object>[] fetchEvents(Map<String, Object> filters) {
        return getDispatchAddresses(getCutOffDateTime(), filters).getDispatchAddresses();
    }

    @Override
    public List<String> fetchDeletionEvents(Map<String, Object> filters) {
        return getDispatchAddresses(getCutOffDateTime(), filters).getDeletedDispatchAddresses();
    }

    @Override
    public HashMap<String, Object>[] createEvent(Subject subject) {
        throw new UnsupportedOperationException();
    }

    @Override
    public HashMap<String, Object>[] createEvent(Subject subject, GeneralEncounter encounter) {
        throw new UnsupportedOperationException();
    }

    private DispatchAddressResponseDTO getDispatchAddresses(Date dateTime, Map<String, Object> filters) {
        return failOnError(super.getResponse(GET_DISPATCH_ADDRESSES_PATH, DispatchAddressResponseDTO.class,
                getAPIFilters(FILTER_BY_DATE_TIME_PARAM, dateTime, filters)));
    }

    public HashMap<String, Object> getDispatchAddress(String addressId) {
        DispatchAddressResponseDTO response = failOnError(super.getSingleEntityResponse(GET_DISPATCH_ADDRESSES_PATH, FILTER_BY_ADDRESS_ID, addressId, DispatchAddressResponseDTO.class));
        return response.getDispatchAddresses() != null && response.getDispatchAddresses().length > 0 ? response.getDispatchAddresses()[0] : null;
    }

    /* Salesforce returns HTTP 200 with the failure in "error" and null lists, which would otherwise read as "nothing changed" */
    private DispatchAddressResponseDTO failOnError(DispatchAddressResponseDTO response) {
        if (StringUtils.hasText(response.getError())) {
            throw new RuntimeException("Salesforce getDispatchAddresses failed: " + response.getError());
        }
        return response;
    }
}
