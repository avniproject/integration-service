package org.avni_integration_service.tanuh.dqs;

import org.avni_integration_service.avni.domain.GeneralEncounter;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.tanuh.domain.TanuhConcepts;
import org.avni_integration_service.tanuh.domain.TanuhConcepts.Concept;

import java.util.Map;

// A Breast Cancer Screening as the service's breast_cancer_screening record: the worker who filled it, the symptoms answer, the
// age, height and weight the form records, the reproductive ages the plausibility rules compare, the on-device model's
// risk result, and the referral. It has no photos.
public final class BreastCancerScreeningRecord {
    private BreastCancerScreeningRecord() {
    }

    public static Map<String, Object> from(GeneralEncounter screening, Subject patient, TanuhConcepts concepts) {
        Answers.Visit visit = new Answers.Visit(screening, concepts);
        Map<String, Object> payload = Envelope.of(screening, patient, concepts, Answers.audit(screening, Envelope.CREATED_BY),
                Answers.audit(screening, Envelope.CREATED_AT));
        Answers.put(payload, "any_breast_symptoms", visit.yesNo(Concept.ANY_BREAST_SYMPTOMS));
        Answers.put(payload, "stated_age", Answers.decimal(visit.get(Concept.BREAST_CANCER_SCREENING_STATED_AGE)));
        Answers.put(payload, "height_cm", Answers.decimal(visit.get(Concept.BREAST_CANCER_SCREENING_HEIGHT)));
        Answers.put(payload, "weight_kg", Answers.decimal(visit.get(Concept.BREAST_CANCER_SCREENING_WEIGHT)));
        Answers.put(payload, "age_at_first_period", Answers.decimal(visit.get(Concept.AGE_AT_FIRST_PERIOD)));
        Answers.put(payload, "age_periods_stopped", Answers.decimal(visit.get(Concept.AGE_PERIODS_STOPPED)));
        Answers.put(payload, "age_at_first_birth", Answers.decimal(visit.get(Concept.AGE_AT_FIRST_BIRTH)));
        Answers.put(payload, "ai_risk_high", highRisk(visit.text(Concept.BREAST_CANCER_SCREENING_AI_RISK), concepts));
        Answers.put(payload, "refer_for_breast_care", visit.yesNo(Concept.REFER_FOR_BREAST_CARE));
        // A hospital chosen from the list, else the name written in for one that is not listed.
        String place = Answers.place(visit.get(Concept.BREAST_CANCER_SCREENING_REFERRAL_FACILITY));
        Answers.put(payload, "place_of_referral_id", place != null ? place : visit.text(Concept.BREAST_CANCER_SCREENING_REFERRAL_OTHER_FACILITY));
        return payload;
    }

    // True for the high-risk answer, false for the low-risk one; null for no answer or any other.
    private static Boolean highRisk(String answer, TanuhConcepts concepts) {
        if (concepts.name(Concept.HIGH_RISK).equalsIgnoreCase(answer)) return true;
        if (concepts.name(Concept.LOW_RISK).equalsIgnoreCase(answer)) return false;
        return null;
    }
}
