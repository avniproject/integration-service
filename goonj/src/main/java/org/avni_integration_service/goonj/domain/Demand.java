package org.avni_integration_service.goonj.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.goonj.util.DateTimeUtil;
import org.avni_integration_service.util.MapUtil;

import java.util.*;
import java.util.stream.Collectors;

@JsonIgnoreProperties(ignoreUnknown = true)
public class Demand implements GoonjEntity{
    private static final String DemandDistrictField = "District";
    private static final String DemandStateField = "State";
    private static final String DemandNameField = "DemandName";
    private static final String DemandTargetCommunity = "TargetCommunity";
    private static final String DemandIdField = "DemandId";
    private static final String DemandIsVoidedField = "IsVoided";
    private static final String DemandStatusField = "DemandStatus";
    private static final String DispatchStatusField = "DispatchStatus";
    private Map<String, Object> response;

    private static final List<String> Core_Fields = Arrays.asList(DemandNameField, DemandDistrictField,
            DemandStateField, DemandIsVoidedField, DemandTargetCommunity);

    public static Demand from(Map<String, Object> demandResponse) {
        Demand demand = new Demand();
        demand.response = demandResponse;
        return demand;
    }

    public Subject subjectWithoutObservations() {
        Subject subject = new Subject();
        subject.setSubjectType("Demand");
        Date demandDate = DateTimeUtil.offsetTimeZone(new Date(), DateTimeUtil.UTC, DateTimeUtil.IST);
        subject.setRegistrationDate(demandDate);
        subject.setAddressMap(getAddressMap(DemandStateField,DemandDistrictField,response));
        subject.setExternalId(MapUtil.getString(DemandIdField, response));
        subject.setFirstName(MapUtil.getString(DemandNameField, response));
        subject.setVoided(MapUtil.getBoolean(DemandIsVoidedField, response));
        String[] arrayOfTCs = MapUtil.getString(DemandTargetCommunity, response) != null ? MapUtil.getString(DemandTargetCommunity, response).split(";") : null;
        subject.addObservation("Target Community", arrayOfTCs);
//        subject.addObservation("Type of Disaster", demandDto.getTypeOfDisaster());
//        subject.addObservation("Number of people", this.getNumberOfPeople());
//        subject.addObservation("Account Name", this.getAccountName());
//        subject.addObservation("AccountId", this.getAccountId());
//        subject.addObservation("DemandId", demandDto.getDemandId());
//        subject.addObservation("demandName", demandDto.getDemandName());
//        subject.addObservation("District", demandDto.getDistrict());
        return subject;
    }

    /* Salesforce fields written back onto a Demand created in Avni, by the concept they go into (the read-only System information fields) */
    private static final Map<String, String> AVNI_DEMAND_LINK_FIELDS = Map.of(
            DemandIdField, "DemandId",
            "AccountId", "AccountId",
            DemandStatusField, "Demand Status",
            DispatchStatusField, "Dispatch Status");

    /**
     * PATCH body that links a Demand created in Avni to its Salesforce Demand. Only these fields change,
     * so what the user entered stays as it is.
     */
    public Map<String, Object> avniDemandLink() {
        Map<String, Object> observations = new HashMap<>();
        AVNI_DEMAND_LINK_FIELDS.forEach((sfField, concept) -> observations.put(concept, response.get(sfField)));
        Map<String, Object> body = new HashMap<>();
        body.put(Subject.ExternalIdFieldName, MapUtil.getString(DemandIdField, response));
        body.put(Subject.FirstNameFieldName, MapUtil.getString(DemandNameField, response));
        body.put("observations", observations);
        return body;
    }

    /* Fields of the link whose value the Avni Demand does not have yet, as "field: Avni value -> Salesforce value"; empty when there is nothing to write */
    public static List<String> linkChanges(Subject avniDemand, Map<String, Object> link) {
        List<String> changes = new ArrayList<>();
        link.forEach((field, value) -> {
            if (field.equals("observations")) return;
            /* Avni returns the name among the observations, though it takes it as a top-level field */
            Object avniValue = field.equals(Subject.FirstNameFieldName) ? avniDemand.getFirstName() : avniDemand.get(field);
            if (!Objects.equals(value, avniValue))
                changes.add(String.format("%s: %s -> %s", field, avniValue, value));
        });
        ((Map<String, Object>) link.get("observations")).forEach((concept, value) -> {
            if (!Objects.equals(value, avniDemand.getObservation(concept)))
                changes.add(String.format("%s: %s -> %s", concept, avniDemand.getObservation(concept), value));
        });
        return changes;
    }

    @Override
    public List<String> getObservationFields() {
        return response.keySet().stream().filter(s -> !Core_Fields.contains(s)).collect(Collectors.toList());
    }

    @Override
    public Object getValue(String responseField) {
        return this.response.get(responseField);
    }
}
