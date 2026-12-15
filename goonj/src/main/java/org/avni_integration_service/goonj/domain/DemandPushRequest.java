package org.avni_integration_service.goonj.domain;

import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.goonj.dto.DemandDTO;
import org.avni_integration_service.goonj.dto.DemandLineDTO;
import org.avni_integration_service.goonj.util.DateTimeUtil;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Turns a Demand registered in Avni into the request for Salesforce's CreateDemandService
 */
public class DemandPushRequest implements DemandConstants {

    private DemandPushRequest() {
    }

    /**
     * @param demand          the Avni Demand subject
     * @param dispatchAddress the Dispatch Address subject chosen on the Demand; its External ID is the Salesforce address ID
     */
    public static DemandDTO from(Subject demand, Subject dispatchAddress) {
        if (dispatchAddress == null)
            throw new RuntimeException(String.format("Dispatch Address not found for Demand %s", demand.getUuid()));
        if (dispatchAddress.getExternalId() == null)
            throw new RuntimeException(String.format("Dispatch Address %s has no Salesforce ID", dispatchAddress.getUuid()));

        DemandDTO dto = new DemandDTO();
        dto.setSourceId(demand.getUuid());
        /* The account comes from the chosen Dispatch Address, which Salesforce owns */
        dto.setNameOfAccount((String) dispatchAddress.getObservation(DISPATCH_ADDRESS_ACCOUNT_NAME));
        dto.setAccountCode((String) dispatchAddress.getObservation(DISPATCH_ADDRESS_ACCOUNT_CODE));
        dto.setDispatchAddressId(dispatchAddress.getExternalId());
        /* Subject.getFirstName() looks in the observations, but the API returns the name as a top-level field */
        dto.setDispatchAddressName(DispatchAddress.salesforceAddressName((String) dispatchAddress.get(Subject.FirstNameFieldName)));

        dto.setTypeOfInitiative(joinMultiSelect(demand.getObservation(TYPE_OF_INITIATIVE)));
        dto.setTypeOfMaterialNeeded(joinMultiSelect(demand.getObservation(TYPE_OF_MATERIAL_NEEDED)));
        dto.setTargetCommunity(joinMultiSelect(demand.getObservation(TARGET_COMMUNITY)));
        dto.setDisasterType((String) demand.getObservation(TYPE_OF_DISASTER));
        dto.setNoOfPeople(toInteger(demand.getObservation(NUMBER_OF_PEOPLE)));
        dto.setInternalDemand((String) demand.getObservation(INTERNAL_DEMAND));
        dto.setIsLocalDemand((String) demand.getObservation(IS_LOCAL_DEMAND));
        dto.setWhetherUrgent((String) demand.getObservation(WHETHER_URGENT));
        dto.setReasonForUrgency((String) demand.getObservation(REASON_FOR_URGENCY));
        dto.setDateOfEngagement(toISTDate(demand.getObservation(DATE_OF_ENGAGEMENT)));
        dto.setDateMaterialRequired(toISTDate(demand.getObservation(TILL_WHEN_REQUIRED)));
        dto.setPocName((String) demand.getObservation(POC_NAME));
        dto.setPocContactNumber(toPhoneNumber(demand.getObservation(POC_CONTACT_NUMBER)));
        dto.setReferenceTeamOthers((String) demand.getObservation(REFERENCE_TEAM_OTHERS));
        dto.setRemarks((String) demand.getObservation(REMARKS));
        dto.setDemandLines(toLines(demand));
        return dto;
    }

    /**
     * Always the Demand's full current list of lines: Salesforce deletes any line missing from the request.
     * A line's SourceId is built from what identifies it, so an edited quantity updates the same Salesforce line.
     */
    static List<DemandLineDTO> toLines(Subject demand) {
        List<String> recordTypes = toList(demand.getObservation(RECORD_TYPE));
        List<DemandLineDTO> lines = new ArrayList<>();
        if (recordTypes.contains(RECORD_TYPE_KIT)) {
            for (Map<String, Object> kit : toGroupList(demand.getObservation(KIT_DETAILS))) {
                lines.add(toKitLine(demand.getUuid(), kit));
            }
        }
        if (recordTypes.contains(RECORD_TYPE_NON_KIT)) {
            DemandLineDTO line = new DemandLineDTO();
            line.setSourceId(lineSourceId(demand.getUuid(), SF_RECORD_TYPE_NON_KIT));
            line.setRecordType(SF_RECORD_TYPE_NON_KIT);
            line.setNonKitMaterial((String) demand.getObservation(NON_KIT_MATERIAL_DETAILS));
            line.setUnit(SF_UNIT);
            lines.add(line);
        }
        List<String> duplicateSourceIds = lines.stream().collect(Collectors.groupingBy(DemandLineDTO::getSourceId, Collectors.counting()))
                .entrySet().stream().filter(e -> e.getValue() > 1).map(Map.Entry::getKey).collect(Collectors.toList());
        if (!duplicateSourceIds.isEmpty())
            throw new RuntimeException(String.format("Demand %s has the same kit type and sub type on more than one line: %s",
                    demand.getUuid(), duplicateSourceIds));
        return lines;
    }

    private static DemandLineDTO toKitLine(String demandUuid, Map<String, Object> kit) {
        String kitType = (String) kit.get(KIT_TYPE);
        String kitSubType = Stream.of(KIT_SUB_TYPE, MARRIAGE_KIT_SUB_TYPE, VAAPSI_KIT_SUB_TYPE)
                .map(kit::get).filter(Objects::nonNull).map(String.class::cast).findFirst().orElse(null);
        DemandLineDTO line = new DemandLineDTO();
        line.setSourceId(lineSourceId(demandUuid, kitType, kitSubType));
        line.setRecordType(SF_RECORD_TYPE_KIT);
        line.setKitType(kitType);
        line.setKitSubType(kitSubType);
        line.setOtherKitDetails((String) kit.get(OTHER_KIT_DETAILS));
        line.setTotalQuantity(toInteger(kit.get(TOTAL_QUANTITY)));
        line.setUnit(SF_UNIT);
        return line;
    }

    static String lineSourceId(String demandUuid, String... parts) {
        return Stream.concat(Stream.of(demandUuid), Arrays.stream(parts).filter(Objects::nonNull))
                .collect(Collectors.joining(LINE_SOURCE_ID_CONNECTOR));
    }

    private static String joinMultiSelect(Object value) {
        List<String> values = toList(value);
        return values.isEmpty() ? null : String.join(MULTI_SELECT_DELIMITER, values);
    }

    private static List<String> toList(Object value) {
        if (value == null) return Collections.emptyList();
        if (value instanceof Collection) return ((Collection<?>) value).stream().map(String.class::cast).collect(Collectors.toList());
        return List.of((String) value);
    }

    /* A repeatable question group comes as a list of answers keyed by concept name */
    private static List<Map<String, Object>> toGroupList(Object value) {
        if (value == null) return Collections.emptyList();
        if (value instanceof Map) return List.of((Map<String, Object>) value);
        return (List<Map<String, Object>>) value;
    }

    private static Integer toInteger(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }

    private static String toISTDate(Object value) {
        if (value == null) return null;
        Date date = DateTimeUtil.offsetTimeZone(DateTimeUtil.convertToDate((String) value), DateTimeUtil.UTC, DateTimeUtil.IST);
        return DateTimeUtil.formatDate(date);
    }

    private static String toPhoneNumber(Object value) {
        if (value == null) return null;
        if (value instanceof Map) return (String) ((Map<String, Object>) value).get(PHONE_NUMBER);
        return value.toString();
    }
}
