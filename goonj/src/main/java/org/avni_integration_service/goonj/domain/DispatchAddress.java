package org.avni_integration_service.goonj.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.goonj.util.DateTimeUtil;
import org.avni_integration_service.util.MapUtil;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@JsonIgnoreProperties(ignoreUnknown = true)
public class DispatchAddress implements GoonjEntity {

    public static final String SUBJECT_TYPE = "Dispatch Address";
    public static final String AddressIdField = "AddressId";
    public static final String LastUpdatedDateTimeField = "LastUpdatedDateTime";
    private static final String AddressNameField = "AddressName";
    private static final String StateField = "State";
    private static final String DistrictField = "District";
    private static final String CreatedDateField = "CreatedDate";
    private static final List<String> Core_Fields = Arrays.asList(AddressIdField, AddressNameField, StateField,
            DistrictField, CreatedDateField, LastUpdatedDateTimeField);
    /* AccountId: we store the account name and code only. SelectedState: always equals State. Country: always India. */
    private static final List<String> Ignored_Fields = Arrays.asList("AccountId", "SelectedState", "Country");
    private Map<String, Object> response;

    public static DispatchAddress from(Map<String, Object> dispatchAddressResponse) {
        DispatchAddress dispatchAddress = new DispatchAddress();
        dispatchAddress.response = dispatchAddressResponse;
        return dispatchAddress;
    }

    public Subject subjectWithoutObservations() {
        Subject subject = new Subject();
        subject.setSubjectType(SUBJECT_TYPE);
        subject.setExternalId(MapUtil.getString(AddressIdField, response));
        subject.setFirstName(MapUtil.getString(AddressNameField, response));
        subject.setRegistrationDate(DateTimeUtil.convertToDateFromGoonjDateString(MapUtil.getString(CreatedDateField, response)));
        subject.setAddressMap(getAddressMap(StateField, DistrictField, response));
        subject.setVoided(false);
        return subject;
    }

    @Override
    public List<String> getObservationFields() {
        return response.keySet().stream().filter(s -> !Core_Fields.contains(s) && !Ignored_Fields.contains(s)).collect(Collectors.toList());
    }

    @Override
    public Object getValue(String responseField) {
        return this.response.get(responseField);
    }
}
