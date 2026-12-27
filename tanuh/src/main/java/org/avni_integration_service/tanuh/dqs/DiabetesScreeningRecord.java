package org.avni_integration_service.tanuh.dqs;

import org.avni_integration_service.avni.domain.GeneralEncounter;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.tanuh.domain.TanuhConcepts;
import org.avni_integration_service.tanuh.domain.TanuhConcepts.Concept;

import java.math.BigDecimal;
import java.util.Map;

// A Diabetes Screening or a Type 1 Diabetes Screening as the service's diabetes_screening record: the worker who filled
// it, the form it came from, height, weight and BMI, and the blood glucose and HbA1c readings with how each was taken.
// typed_in and raised_reading are worked out here because the service's hourly district comparisons read only what the
// record carries. It has no photos.
public final class DiabetesScreeningRecord {
    // The card's cut-offs for a raised reading: blood glucose 200 mg/dL or more, HbA1c 6.5% or more. Not a setting.
    static final BigDecimal RAISED_GLUCOSE = new BigDecimal("200");
    static final BigDecimal RAISED_HBA1C = new BigDecimal("6.5");

    private DiabetesScreeningRecord() {
    }

    public static Map<String, Object> from(GeneralEncounter screening, Subject patient, TanuhConcepts concepts) {
        Answers.Visit visit = new Answers.Visit(screening, concepts);
        Map<String, Object> payload = Envelope.of(screening, patient, concepts, Answers.audit(screening, Envelope.CREATED_BY),
                Answers.audit(screening, Envelope.CREATED_AT));
        Answers.put(payload, "form_name", screening.getEncounterType());
        Answers.put(payload, "height_cm", Answers.decimal(visit.get(Concept.DIABETES_SCREENING_HEIGHT)));
        Answers.put(payload, "weight_kg", Answers.decimal(visit.get(Concept.DIABETES_SCREENING_WEIGHT)));
        Answers.put(payload, "bmi", Answers.decimal(visit.get(Concept.DIABETES_SCREENING_BMI)));
        Reading glucose = Reading.of(visit, Concept.BLOOD_GLUCOSE_CAPTURE_METHOD, Concept.BLOOD_GLUCOSE_DEVICE_VALUE, Concept.BLOOD_GLUCOSE_MANUAL_VALUE);
        Answers.put(payload, "glucose_value", glucose.value());
        Answers.put(payload, "glucose_manual", glucose.typed());
        Answers.put(payload, "glucose_device_details", visit.text(Concept.BLOOD_GLUCOSE_DEVICE_DETAILS));
        Reading hba1c = Reading.of(visit, Concept.HBA1C_CAPTURE_METHOD, Concept.HBA1C_DEVICE_VALUE, Concept.HBA1C_MANUAL_VALUE);
        Answers.put(payload, "hba1c_value", hba1c.value());
        Answers.put(payload, "hba1c_manual", hba1c.typed());
        Answers.put(payload, "hba1c_device_details", visit.text(Concept.HBA1C_DEVICE_DETAILS));
        // Left out with no reading at all, so the comparisons leave the screening out rather than count it as a no.
        if (glucose.value() != null || hba1c.value() != null) {
            payload.put("typed_in", Boolean.TRUE.equals(glucose.typed()) || Boolean.TRUE.equals(hba1c.typed()));
            payload.put("raised_reading", glucose.atLeast(RAISED_GLUCOSE) || hba1c.atLeast(RAISED_HBA1C));
        }
        return payload;
    }

    // One reading: the value its capture method names, and whether it was typed in. Both null when the method is
    // unanswered or unknown, or the value it names is empty, as the risk answer is read (case aside).
    private record Reading(BigDecimal value, Boolean typed) {
        static Reading of(Answers.Visit visit, Concept method, Concept device, Concept manual) {
            String answer = visit.text(method);
            boolean typed = visit.concepts().name(Concept.MANUAL_RUN).equalsIgnoreCase(answer);
            boolean fromDevice = visit.concepts().name(Concept.DEVICE_RUN).equalsIgnoreCase(answer);
            BigDecimal value = typed ? Answers.decimal(visit.get(manual)) : fromDevice ? Answers.decimal(visit.get(device)) : null;
            return value == null ? new Reading(null, null) : new Reading(value, typed);
        }

        boolean atLeast(BigDecimal cutOff) {
            return value != null && value.compareTo(cutOff) >= 0;
        }
    }
}
