package org.avni_integration_service.goonj.domain;

/**
 * Concept names on the Avni "Demand Registration" form (Goonj Revamp UAT, 14 Dec 2026)
 * and the values Salesforce's CreateDemandService expects
 */
public interface DemandConstants {

    String RESOURCE_CREATE_DEMAND = "CreateDemandService";
    String DEMAND_SUBJECT_TYPE = "Demand";

    /* Demand Information */
    String DATE_OF_ENGAGEMENT = "Date of engagement";
    String INTERNAL_DEMAND = "Internal demand";
    String TYPE_OF_MATERIAL_NEEDED = "Type of material needed";
    String TYPE_OF_INITIATIVE = "Type of Initiative";
    String TYPE_OF_DISASTER = "Type of Disaster";
    String TARGET_COMMUNITY = "Target Community";
    String NUMBER_OF_PEOPLE = "Number of people";
    String TILL_WHEN_REQUIRED = "Till when is the material required";
    String WHETHER_URGENT = "Whether material is on an urgent basis?";
    String REASON_FOR_URGENCY = "Reason for urgency";
    String IS_LOCAL_DEMAND = "Is Local Demand";
    String REFERENCE_TEAM_OTHERS = "Reference Team-others";
    String REMARKS = "Any Other Remark";

    /* Address details */
    String DISPATCH_ADDRESS = "Dispatch Address";
    String POC_NAME = "POC Name";
    String POC_CONTACT_NUMBER = "POC Contact Number";
    String PHONE_NUMBER = "phoneNumber";

    /* On the Dispatch Address subject, pulled from Salesforce */
    String DISPATCH_ADDRESS_ACCOUNT_NAME = "Account  name";
    String DISPATCH_ADDRESS_ACCOUNT_CODE = "Account code";

    /* Demand Line Item */
    String RECORD_TYPE = "Select a record type";
    String RECORD_TYPE_KIT = "General - Kit Material";
    String RECORD_TYPE_NON_KIT = "General - Non Kit Material";
    String NON_KIT_MATERIAL_DETAILS = "Material Details";
    String KIT_DETAILS = "Kit Details ref";
    String KIT_TYPE = "Kit type";
    String KIT_SUB_TYPE = "Kit Sub Type";
    String MARRIAGE_KIT_SUB_TYPE = "Marriage Kits Subtype";
    String VAAPSI_KIT_SUB_TYPE = "Vaapsi sub type";
    String OTHER_KIT_DETAILS = "Other Kit Details";
    String TOTAL_QUANTITY = "Total Quantity";

    String SF_RECORD_TYPE_KIT = "Kit_Material";
    String SF_RECORD_TYPE_NON_KIT = "Non_Kit_Material";
    String SF_UNIT = "Nos";
    String LINE_SOURCE_ID_CONNECTOR = "#";
    String MULTI_SELECT_DELIMITER = ";";

    /* CreateDemandService response: errors come back with HTTP 200, so the body must be checked */
    String RESPONSE_STATUS_CODE = "StatusCode";
    String RESPONSE_ERROR = "error";
    String RESPONSE_RECORD = "Record";
    String RESPONSE_DEMAND_LINES = "DemandLines";
    String RESPONSE_DEMAND_ID = "DemandId";
    String RESPONSE_DEMAND_NAME = "DemandName";
    int RESPONSE_STATUS_OK = 200;
}
