package org.avni_integration_service.goonj.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.HashMap;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"error", "DispatchAddresses", "DeletedDispatchAddresses"})
public class DispatchAddressResponseDTO {

    /* Salesforce reports failures here with HTTP 200, and the two lists come back null */
    @JsonProperty("error")
    private String error = null;
    @JsonProperty("DispatchAddresses")
    private HashMap<String, Object>[] dispatchAddresses = null;
    @JsonProperty("DeletedDispatchAddresses")
    private List<String> deletedDispatchAddresses = null;

    public DispatchAddressResponseDTO() {
    }

    @JsonProperty("error")
    public String getError() {
        return error;
    }

    @JsonProperty("error")
    public void setError(String error) {
        this.error = error;
    }

    @JsonProperty("DispatchAddresses")
    public HashMap<String, Object>[] getDispatchAddresses() {
        return dispatchAddresses;
    }

    @JsonProperty("DispatchAddresses")
    public void setDispatchAddresses(HashMap<String, Object>[] dispatchAddresses) {
        this.dispatchAddresses = dispatchAddresses;
    }

    @JsonProperty("DeletedDispatchAddresses")
    public List<String> getDeletedDispatchAddresses() {
        return deletedDispatchAddresses;
    }

    @JsonProperty("DeletedDispatchAddresses")
    public void setDeletedDispatchAddresses(List<String> deletedDispatchAddresses) {
        this.deletedDispatchAddresses = deletedDispatchAddresses;
    }
}
