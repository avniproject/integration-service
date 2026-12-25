package org.avni_integration_service.tanuh.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.avni_integration_service.tanuh.domain.TanuhConcepts.Concept.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

// The bundled names, checked against the names Tanuh's configuration creates.
public class TanuhNamesTest {
    private final TanuhConcepts concepts = TanuhConceptsFixture.defaults();

    @Test
    public void theQualityVerdictIsWrittenToTheseConcepts() {
        assertEquals(List.of("QC status", "QC Pass", "QC Fail", "QC check time"),
                List.of(concepts.name(QC_STATUS), concepts.name(QC_PASS), concepts.name(QC_FAIL), concepts.name(QC_CHECK_TIME)));
        assertEquals("OCSHR Call Made", concepts.name(OCSHR_CALL_MADE));
    }

    @Test
    public void theFormsQuestionsAreNamedAsOnTanuhsForms() {
        assertEquals(List.of("Oral Screening", "Take photos of all lesions and 1 photo without lesion", "ORAL SCREENING",
                        "Oral Image", "Suspicious Lesion?", "Yes"),
                List.of(concepts.name(ORAL_SCREENING), concepts.name(TAKE_PHOTOS), concepts.name(GUIDED_PHOTOS),
                        concepts.name(ORAL_IMAGE), concepts.name(SUSPICIOUS_LESION), concepts.name(YES)));
        assertEquals("Photo 3 — AI verdict", concepts.name(LEGACY_AI_VERDICT, 3));
        assertEquals(List.of("Breast Cancer Screening", "PS Risk Class", "HIGH RISK", "LOW RISK", "PS Breast referral facility"),
                List.of(concepts.name(BREAST_CANCER_SCREENING), concepts.name(BREAST_CANCER_SCREENING_AI_RISK), concepts.name(HIGH_RISK),
                        concepts.name(LOW_RISK), concepts.name(BREAST_CANCER_SCREENING_REFERRAL_FACILITY)));
        // Spelt "Egde" on Tanuh UAT's Oral Screening form (bundle of 20 Nov 2026); the job must ask for it as spelt.
        assertEquals("Egde AI Final Verdict", concepts.name(EDGE_AI_FINAL_VERDICT));
    }

    // As on Tanuh UAT's two diabetes forms (bundle of 24 Dec 2026). "Device Details" has a capital D there.
    @Test
    public void theDiabetesFormsQuestionsAreNamedAsOnTanuhsForms() {
        assertEquals(List.of("Diabetes Screening", "Type 1 Diabetes Screening", "Height", "Weight", "BMI",
                        "Blood Glucose capture method", "Blood Glucose value from device", "Device Details",
                        "Blood Glucose value entered manually", "HbA1c capture method", "HbA1c value from device",
                        "HbA1c device details", "HbA1c value entered manually", "Device run", "Manual run"),
                List.of(concepts.name(DIABETES_SCREENING), concepts.name(TYPE_1_DIABETES_SCREENING), concepts.name(DIABETES_SCREENING_HEIGHT),
                        concepts.name(DIABETES_SCREENING_WEIGHT), concepts.name(DIABETES_SCREENING_BMI), concepts.name(BLOOD_GLUCOSE_CAPTURE_METHOD),
                        concepts.name(BLOOD_GLUCOSE_DEVICE_VALUE), concepts.name(BLOOD_GLUCOSE_DEVICE_DETAILS), concepts.name(BLOOD_GLUCOSE_MANUAL_VALUE),
                        concepts.name(HBA1C_CAPTURE_METHOD), concepts.name(HBA1C_DEVICE_VALUE), concepts.name(HBA1C_DEVICE_DETAILS),
                        concepts.name(HBA1C_MANUAL_VALUE), concepts.name(DEVICE_RUN), concepts.name(MANUAL_RUN)));
    }
}
