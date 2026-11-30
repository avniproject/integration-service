package org.avni_integration_service.tanuh.dqs;

import org.avni_integration_service.avni.domain.GeneralEncounter;
import org.avni_integration_service.tanuh.domain.TanuhConceptsFixture;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.avni_integration_service.tanuh.dqs.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

public class BreastCancerScreeningRecordTest {
    // A Breast Cancer Screening as /api/encounter answers for one, with the questions the job reads answered.
    private static GeneralEncounter breastCancerScreening() {
        GeneralEncounter s = visit("b1", "Breast Cancer Screening", WORKER, WORKER);
        s.addObservation("PS Any breast symptoms", "No");
        s.addObservation("PS Age years", 45);
        s.addObservation("PS Height cm", 155.5);
        s.addObservation("PS Weight kg", 58);
        s.addObservation("PS Age at first period years", 13);
        s.addObservation("PS Age periods stopped years", 44);
        s.addObservation("PS Age at first birth years", 22);
        s.addObservation("PS Risk Class", "HIGH RISK");
        s.addObservation("PS Refer for breast care", "Yes");
        return s;
    }

    private static Map<String, Object> record(GeneralEncounter s) {
        return BreastCancerScreeningRecord.from(s, patient(), TanuhConceptsFixture.defaults());
    }

    @Test
    public void theEnvelopeIsTheScreeningsAndItsPatients() {
        Map<String, Object> record = record(breastCancerScreening());

        assertEquals("b1", record.get("record_id"));
        assertEquals("patient-1", record.get("beneficiary_id"));
        assertEquals(WORKER, record.get("worker_id"));
        assertEquals("625529", record.get("village_id"));
        assertEquals(VISIT_AT, record.get("visit_at"));
        assertEquals(CREATED_AT, record.get("recorded_at"));
        assertEquals(MODIFIED_AT, record.get("received_at"));
        assertEquals(new BigDecimal("13.0712"), record.get("gps_lat"));
    }

    @Test
    public void theAnswersAreSentAsTheServicesFields() {
        Map<String, Object> record = record(breastCancerScreening());

        assertEquals(false, record.get("any_breast_symptoms"));
        assertEquals(new BigDecimal("45"), record.get("stated_age"));
        assertEquals(new BigDecimal("155.5"), record.get("height_cm"));
        assertEquals(new BigDecimal("58"), record.get("weight_kg"));
        assertEquals(new BigDecimal("13"), record.get("age_at_first_period"));
        assertEquals(new BigDecimal("44"), record.get("age_periods_stopped"));
        assertEquals(new BigDecimal("22"), record.get("age_at_first_birth"));
        assertEquals(true, record.get("ai_risk_high"));
        assertEquals(true, record.get("refer_for_breast_care"));
        assertFalse(record.containsKey("image_urls"));
    }

    @Test
    public void lowRiskIsFalseAndAnyOtherRiskAnswerIsLeftOut() {
        GeneralEncounter low = breastCancerScreening();
        low.addObservation("PS Risk Class", "LOW RISK");
        assertEquals(false, record(low).get("ai_risk_high"));

        GeneralEncounter odd = breastCancerScreening();
        odd.addObservation("PS Risk Class", "Unknown");
        assertFalse(record(odd).containsKey("ai_risk_high"));
    }

    @Test
    public void unansweredQuestionsAreLeftOut() {
        Map<String, Object> record = record(visit("b2", "Breast Cancer Screening", WORKER, WORKER));

        for (String field : new String[]{"any_breast_symptoms", "stated_age", "height_cm", "weight_kg", "age_at_first_period",
                "age_periods_stopped", "age_at_first_birth", "ai_risk_high", "refer_for_breast_care", "place_of_referral_id"})
            assertFalse(record.containsKey(field), field);
    }

    // A hospital from the list comes as its address levels; one not listed is written in instead.
    @Test
    public void theReferralPlaceIsTheListedHospitalElseTheOneWrittenIn() {
        GeneralEncounter listed = breastCancerScreening();
        listed.addObservation("PS Breast referral facility", Map.of("Facility", "Kidwai Memorial Institute"));
        listed.addObservation("PS Breast referral other facility", "Somewhere else");
        assertEquals("Kidwai Memorial Institute", record(listed).get("place_of_referral_id"));

        GeneralEncounter writtenIn = breastCancerScreening();
        writtenIn.addObservation("PS Breast referral other facility", "Private clinic, Hoskote");
        assertEquals("Private clinic, Hoskote", record(writtenIn).get("place_of_referral_id"));
    }
}
