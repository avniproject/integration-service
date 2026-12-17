package org.avni_integration_service.goonj.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;

/**
 * A Demand sent to Salesforce's CreateDemandService, which upserts on SourceId (the Avni subject UUID).
 * The request body is a bare JSON array of these, with no wrapper object.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DemandDTO {
    @JsonProperty("SourceId")
    private String sourceId;
    @JsonProperty("NameOfAccount")
    private String nameOfAccount;
    @JsonProperty("AccountCode")
    private String accountCode;
    @JsonProperty("DispatchAddressId")
    private String dispatchAddressId;
    @JsonProperty("DispatchAddressName")
    private String dispatchAddressName;
    @JsonProperty("TypeofInitiative")
    private String typeOfInitiative;
    @JsonProperty("TargetCommunity")
    private String targetCommunity;
    @JsonProperty("DisasterType")
    private String disasterType;
    @JsonProperty("NoOfPeople")
    private Integer noOfPeople;
    @JsonProperty("InternalDemand")
    private String internalDemand;
    @JsonProperty("IsLocalDemand")
    private String isLocalDemand;
    @JsonProperty("WhetherUrgent")
    private String whetherUrgent;
    @JsonProperty("ReasonForUrgency")
    private String reasonForUrgency;
    @JsonProperty("DateMaterialRequired")
    private String dateMaterialRequired;
    @JsonProperty("DateOfEngagement")
    private String dateOfEngagement;
    @JsonProperty("POCName")
    private String pocName;
    @JsonProperty("POCContactNumber")
    private String pocContactNumber;
    @JsonProperty("ReferenceTeamOthers")
    private String referenceTeamOthers;
    @JsonProperty("TypeOfMaterialNeeded")
    private String typeOfMaterialNeeded;
    @JsonProperty("Remarks")
    private String remarks;
    @JsonProperty("DemandLines")
    private List<DemandLineDTO> demandLines = new ArrayList<>();

    public String getSourceId() {
        return sourceId;
    }

    public void setSourceId(String sourceId) {
        this.sourceId = sourceId;
    }

    public String getNameOfAccount() {
        return nameOfAccount;
    }

    public void setNameOfAccount(String nameOfAccount) {
        this.nameOfAccount = nameOfAccount;
    }

    public String getAccountCode() {
        return accountCode;
    }

    public void setAccountCode(String accountCode) {
        this.accountCode = accountCode;
    }

    public String getDispatchAddressId() {
        return dispatchAddressId;
    }

    public void setDispatchAddressId(String dispatchAddressId) {
        this.dispatchAddressId = dispatchAddressId;
    }

    public String getDispatchAddressName() {
        return dispatchAddressName;
    }

    public void setDispatchAddressName(String dispatchAddressName) {
        this.dispatchAddressName = dispatchAddressName;
    }

    public String getTypeOfInitiative() {
        return typeOfInitiative;
    }

    public void setTypeOfInitiative(String typeOfInitiative) {
        this.typeOfInitiative = typeOfInitiative;
    }

    public String getTargetCommunity() {
        return targetCommunity;
    }

    public void setTargetCommunity(String targetCommunity) {
        this.targetCommunity = targetCommunity;
    }

    public String getDisasterType() {
        return disasterType;
    }

    public void setDisasterType(String disasterType) {
        this.disasterType = disasterType;
    }

    public Integer getNoOfPeople() {
        return noOfPeople;
    }

    public void setNoOfPeople(Integer noOfPeople) {
        this.noOfPeople = noOfPeople;
    }

    public String getInternalDemand() {
        return internalDemand;
    }

    public void setInternalDemand(String internalDemand) {
        this.internalDemand = internalDemand;
    }

    public String getIsLocalDemand() {
        return isLocalDemand;
    }

    public void setIsLocalDemand(String isLocalDemand) {
        this.isLocalDemand = isLocalDemand;
    }

    public String getWhetherUrgent() {
        return whetherUrgent;
    }

    public void setWhetherUrgent(String whetherUrgent) {
        this.whetherUrgent = whetherUrgent;
    }

    public String getReasonForUrgency() {
        return reasonForUrgency;
    }

    public void setReasonForUrgency(String reasonForUrgency) {
        this.reasonForUrgency = reasonForUrgency;
    }

    public String getDateMaterialRequired() {
        return dateMaterialRequired;
    }

    public void setDateMaterialRequired(String dateMaterialRequired) {
        this.dateMaterialRequired = dateMaterialRequired;
    }

    public String getDateOfEngagement() {
        return dateOfEngagement;
    }

    public void setDateOfEngagement(String dateOfEngagement) {
        this.dateOfEngagement = dateOfEngagement;
    }

    public String getPocName() {
        return pocName;
    }

    public void setPocName(String pocName) {
        this.pocName = pocName;
    }

    public String getPocContactNumber() {
        return pocContactNumber;
    }

    public void setPocContactNumber(String pocContactNumber) {
        this.pocContactNumber = pocContactNumber;
    }

    public String getReferenceTeamOthers() {
        return referenceTeamOthers;
    }

    public void setReferenceTeamOthers(String referenceTeamOthers) {
        this.referenceTeamOthers = referenceTeamOthers;
    }

    public String getTypeOfMaterialNeeded() {
        return typeOfMaterialNeeded;
    }

    public void setTypeOfMaterialNeeded(String typeOfMaterialNeeded) {
        this.typeOfMaterialNeeded = typeOfMaterialNeeded;
    }

    public String getRemarks() {
        return remarks;
    }

    public void setRemarks(String remarks) {
        this.remarks = remarks;
    }

    public List<DemandLineDTO> getDemandLines() {
        return demandLines;
    }

    public void setDemandLines(List<DemandLineDTO> demandLines) {
        this.demandLines = demandLines;
    }
}
