package org.avni_integration_service.goonj.repository;

import org.avni_integration_service.avni.client.AvniHttpClient;
import org.avni_integration_service.avni.domain.GeneralEncounter;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.goonj.GoonjEntityType;
import org.avni_integration_service.goonj.config.GoonjContextProvider;
import org.avni_integration_service.avni.repository.AvniSubjectRepository;
import org.avni_integration_service.goonj.domain.DemandConstants;
import org.avni_integration_service.goonj.domain.DemandPushRequest;
import org.avni_integration_service.goonj.dto.DemandDTO;
import org.avni_integration_service.goonj.dto.DemandsResponseDTO;
import org.avni_integration_service.goonj.exceptions.GoonjAvniRestException;
import org.avni_integration_service.goonj.util.DateTimeUtil;
import org.avni_integration_service.integration_data.repository.IntegratingEntityStatusRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.*;

@Component("DemandRepository")
public class DemandRepository extends GoonjBaseRepository implements DemandConstants {

    public static final String GET_DEMANDS_PATH = "DemandService/getDemands";
    public static final String DEMAND_ID = "demandId";
    public static final String FILTER_BY_DATE_TIME_PARAM = "dateTimestamp";

    private final AvniSubjectRepository avniSubjectRepository;

    @Autowired
    public DemandRepository(IntegratingEntityStatusRepository integratingEntityStatusRepository,
                            @Qualifier("GoonjRestTemplate")RestTemplate restTemplate,
                            AvniHttpClient avniHttpClient, GoonjContextProvider goonjContextProvider,
                            AvniSubjectRepository avniSubjectRepository) {
        super(integratingEntityStatusRepository, restTemplate,
                GoonjEntityType.Demand.name(), avniHttpClient, goonjContextProvider);
        this.avniSubjectRepository = avniSubjectRepository;
    }

    @Override
    public HashMap<String, Object>[] fetchEvents(Map<String, Object> filters) {
        return getDemands(getCutOffDateTime(), filters).getDemands();
    }

    @Override
    public List<String> fetchDeletionEvents(Map<String, Object> filters) {
        return getDemands(getCutOffDateTime(), filters).getDeletedDemands();
    }

    /**
     * Sends a Demand registered in Avni to Salesforce. Salesforce upserts it on the Avni UUID, and reports
     * failures with HTTP 200 and the error in the body, so the body is checked here.
     */
    @Override
    public HashMap<String, Object>[] createEvent(Subject subject) {
        Subject dispatchAddress = getDispatchAddress(subject);
        List<DemandDTO> request = List.of(DemandPushRequest.from(subject, dispatchAddress));
        HashMap<String, Object>[] response = super.createSingleEntity(RESOURCE_CREATE_DEMAND, new HttpEntity<>(request));
        checkResponse(response, request);
        return new HashMap[]{(HashMap<String, Object>) response[0].get(RESPONSE_RECORD)};
    }

    private Subject getDispatchAddress(Subject subject) {
        String dispatchAddressUuid = (String) subject.getObservation(DISPATCH_ADDRESS);
        if (dispatchAddressUuid == null)
            throw new RuntimeException(String.format("Dispatch Address is not selected on Demand %s", subject.getUuid()));
        return avniSubjectRepository.getSubject(dispatchAddressUuid);
    }

    static void checkResponse(HashMap<String, Object>[] response, List<DemandDTO> request) {
        if (response == null || response.length == 0)
            throw new GoonjAvniRestException(null, null, "Empty response from Salesforce", Map.of("request", request));
        HashMap<String, Object> result = response[0];
        List<String> errors = new ArrayList<>();
        if (!isOk(result)) errors.add(String.valueOf(result.get(RESPONSE_ERROR)));
        Map<String, Object> record = (Map<String, Object>) result.get(RESPONSE_RECORD);
        List<Map<String, Object>> lines = record == null ? null : (List<Map<String, Object>>) record.get(RESPONSE_DEMAND_LINES);
        if (lines != null) {
            lines.stream().filter(line -> !isOk(line))
                    .forEach(line -> errors.add(String.format("Line %s: %s", line.get("SourceId"), line.get(RESPONSE_ERROR))));
        }
        if (!errors.isEmpty())
            throw new GoonjAvniRestException(null, null, String.join("; ", errors), Map.of("request", request, "response", result));
    }

    private static boolean isOk(Map<String, Object> result) {
        Object statusCode = result.get(RESPONSE_STATUS_CODE);
        return statusCode instanceof Number && ((Number) statusCode).intValue() == RESPONSE_STATUS_OK && result.get(RESPONSE_ERROR) == null;
    }

    @Override
    public HashMap<String, Object>[] createEvent(Subject subject, GeneralEncounter encounter) {
        throw new UnsupportedOperationException();
    }

    public DemandsResponseDTO getDemands(Date dateTime, Map<String, Object> filters) {
        return super.getResponse(GET_DEMANDS_PATH, DemandsResponseDTO.class,
                getAPIFilters(FILTER_BY_DATE_TIME_PARAM, dateTime, filters));
    }

    public HashMap<String, Object> getDemand(String uuid) {
        DemandsResponseDTO response = super.getSingleEntityResponse(GET_DEMANDS_PATH, DEMAND_ID, uuid, DemandsResponseDTO.class);
        return response.getDemands().length > 0 ? response.getDemands()[0] : null;
    }
}