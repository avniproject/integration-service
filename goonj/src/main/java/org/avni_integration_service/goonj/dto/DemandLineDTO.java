package org.avni_integration_service.goonj.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * One line of a Demand sent to Salesforce's CreateDemandService.
 * Salesforce upserts lines on SourceId and deletes the ones missing from the request.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DemandLineDTO {
    @JsonProperty("SourceId")
    private String sourceId;
    @JsonProperty("RecordType")
    private String recordType;
    @JsonProperty("KitType")
    private String kitType;
    @JsonProperty("KitSubType")
    private String kitSubType;
    @JsonProperty("OtherKitDetails")
    private String otherKitDetails;
    @JsonProperty("NonKitMaterial")
    private String nonKitMaterial;
    @JsonProperty("TotalQuantity")
    private Integer totalQuantity;
    @JsonProperty("Unit")
    private String unit;

    public String getSourceId() {
        return sourceId;
    }

    public void setSourceId(String sourceId) {
        this.sourceId = sourceId;
    }

    public String getRecordType() {
        return recordType;
    }

    public void setRecordType(String recordType) {
        this.recordType = recordType;
    }

    public String getKitType() {
        return kitType;
    }

    public void setKitType(String kitType) {
        this.kitType = kitType;
    }

    public String getKitSubType() {
        return kitSubType;
    }

    public void setKitSubType(String kitSubType) {
        this.kitSubType = kitSubType;
    }

    public String getOtherKitDetails() {
        return otherKitDetails;
    }

    public void setOtherKitDetails(String otherKitDetails) {
        this.otherKitDetails = otherKitDetails;
    }

    public String getNonKitMaterial() {
        return nonKitMaterial;
    }

    public void setNonKitMaterial(String nonKitMaterial) {
        this.nonKitMaterial = nonKitMaterial;
    }

    public Integer getTotalQuantity() {
        return totalQuantity;
    }

    public void setTotalQuantity(Integer totalQuantity) {
        this.totalQuantity = totalQuantity;
    }

    public String getUnit() {
        return unit;
    }

    public void setUnit(String unit) {
        this.unit = unit;
    }
}
