package org.avni_integration_service.tanuh.dqs;

import org.avni_integration_service.avni.domain.GeneralEncounter;
import org.avni_integration_service.tanuh.domain.TanuhConceptsFixture;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.avni_integration_service.tanuh.dqs.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

public class DiabetesScreeningRecordTest {
    private static final String GLUCOSE_METHOD = "Blood Glucose capture method";
    private static final String GLUCOSE_DEVICE = "Blood Glucose value from device";
    private static final String GLUCOSE_TYPED = "Blood Glucose value entered manually";
    private static final String HBA1C_METHOD = "HbA1c capture method";
    private static final String HBA1C_DEVICE = "HbA1c value from device";
    private static final String HBA1C_TYPED = "HbA1c value entered manually";

    // A Diabetes Screening as /api/encounter answers for one, with both readings taken on the device.
    private static GeneralEncounter diabetesScreening() {
        GeneralEncounter s = visit("d1", "Diabetes Screening", WORKER, WORKER);
        s.addObservation("Height", 160);
        s.addObservation("Weight", 62.5);
        s.addObservation("BMI", 24.4);
        s.addObservation(GLUCOSE_METHOD, "Device run");
        s.addObservation(GLUCOSE_DEVICE, 145);
        s.addObservation("Device Details", "Glucometer 1");
        s.addObservation(HBA1C_METHOD, "Device run");
        s.addObservation(HBA1C_DEVICE, 6.1);
        s.addObservation("HbA1c device details", "HbA1c analyser 1");
        return s;
    }

    // A screening with only the questions given, so each reading case starts from nothing.
    private static GeneralEncounter answered(Object... questionsAndAnswers) {
        GeneralEncounter s = visit("d2", "Diabetes Screening", WORKER, WORKER);
        for (int i = 0; i < questionsAndAnswers.length; i += 2)
            s.addObservation((String) questionsAndAnswers[i], questionsAndAnswers[i + 1]);
        return s;
    }

    private static Map<String, Object> record(GeneralEncounter s) {
        return DiabetesScreeningRecord.from(s, patient(), TanuhConceptsFixture.defaults());
    }

    @Test
    public void theEnvelopeIsTheScreeningsAndItsPatients() {
        Map<String, Object> record = record(diabetesScreening());

        assertEquals("d1", record.get("record_id"));
        assertEquals("patient-1", record.get("beneficiary_id"));
        assertEquals(WORKER, record.get("worker_id"));
        assertEquals("625529", record.get("village_id"));
        assertEquals(VISIT_AT, record.get("visit_at"));
        assertEquals(CREATED_AT, record.get("recorded_at"));
        assertEquals(MODIFIED_AT, record.get("received_at"));
        assertEquals(new BigDecimal("13.0712"), record.get("gps_lat"));
    }

    @Test
    public void theRecordNamesTheFormItCameFrom() {
        assertEquals("Diabetes Screening", record(diabetesScreening()).get("form_name"));
        assertEquals("Type 1 Diabetes Screening", record(visit("t1", "Type 1 Diabetes Screening", WORKER, WORKER)).get("form_name"));
    }

    @Test
    public void theAnswersAreSentAsTheServicesFields() {
        Map<String, Object> record = record(diabetesScreening());

        assertEquals(new BigDecimal("160"), record.get("height_cm"));
        assertEquals(new BigDecimal("62.5"), record.get("weight_kg"));
        assertEquals(new BigDecimal("24.4"), record.get("bmi"));
        assertEquals(new BigDecimal("145"), record.get("glucose_value"));
        assertEquals(false, record.get("glucose_manual"));
        assertEquals("Glucometer 1", record.get("glucose_device_details"));
        assertEquals(new BigDecimal("6.1"), record.get("hba1c_value"));
        assertEquals(false, record.get("hba1c_manual"));
        assertEquals("HbA1c analyser 1", record.get("hba1c_device_details"));
        assertEquals(false, record.get("typed_in"));
        assertEquals(false, record.get("raised_reading"));
        assertFalse(record.containsKey("image_urls"));
    }

    // The story's capture-method table: the method says which value is the reading, and whether it was typed.
    @Test
    public void theCaptureMethodSaysWhichGlucoseValueIsTheReading() {
        assertReading(record(answered(GLUCOSE_METHOD, "Device run", GLUCOSE_DEVICE, 145)), "glucose", "145", false);
        assertReading(record(answered(GLUCOSE_METHOD, "Manual run", GLUCOSE_TYPED, 150)), "glucose", "150", true);
        assertReading(record(answered(GLUCOSE_METHOD, "Device run", GLUCOSE_DEVICE, 145, GLUCOSE_TYPED, 150)), "glucose", "145", false);
        assertNoReading(record(answered(GLUCOSE_DEVICE, 145)), "glucose");
    }

    @Test
    public void theCaptureMethodSaysWhichHba1cValueIsTheReading() {
        assertReading(record(answered(HBA1C_METHOD, "Device run", HBA1C_DEVICE, 6.1)), "hba1c", "6.1", false);
        assertReading(record(answered(HBA1C_METHOD, "Manual run", HBA1C_TYPED, 6.3)), "hba1c", "6.3", true);
        assertReading(record(answered(HBA1C_METHOD, "Device run", HBA1C_DEVICE, 6.1, HBA1C_TYPED, 6.3)), "hba1c", "6.1", false);
        assertNoReading(record(answered(HBA1C_DEVICE, 6.1)), "hba1c");
    }

    // As the risk answer is read: Avni gives the answer's name, and a change of case on the form is still the answer.
    @Test
    public void theCaptureMethodIsReadWhateverItsCase() {
        assertReading(record(answered(GLUCOSE_METHOD, "device run", GLUCOSE_DEVICE, 145)), "glucose", "145", false);
        assertReading(record(answered(HBA1C_METHOD, "MANUAL RUN", HBA1C_TYPED, 6.3)), "hba1c", "6.3", true);
    }

    // A method with nothing in the value it names is no reading, and so is a method the job does not know.
    @Test
    public void aMethodWithoutItsValueOrAnUnknownMethodIsNoReading() {
        assertNoReading(record(answered(GLUCOSE_METHOD, "Device run", GLUCOSE_TYPED, 150)), "glucose");
        assertNoReading(record(answered(GLUCOSE_METHOD, "Manual run", GLUCOSE_DEVICE, 145)), "glucose");
        assertNoReading(record(answered(HBA1C_METHOD, "Not done", HBA1C_DEVICE, 6.1)), "hba1c");
        Map<String, Object> none = record(answered(GLUCOSE_METHOD, "Device run", HBA1C_METHOD, "Manual run"));
        assertFalse(none.containsKey("typed_in"));
        assertFalse(none.containsKey("raised_reading"));
    }

    // The story's typed-in and raised table: either reading typed, either reading at or over its cut-off.
    @Test
    public void typedInAndRaisedAreWorkedOutFromBothReadings() {
        assertTypedAndRaised(record(answered(GLUCOSE_METHOD, "Device run", GLUCOSE_DEVICE, 199)), false, false);
        assertTypedAndRaised(record(answered(GLUCOSE_METHOD, "Device run", GLUCOSE_DEVICE, 200)), false, true);
        assertTypedAndRaised(record(answered(HBA1C_METHOD, "Manual run", HBA1C_TYPED, 6.4)), true, false);
        assertTypedAndRaised(record(answered(HBA1C_METHOD, "Device run", HBA1C_DEVICE, 6.5)), false, true);
        assertTypedAndRaised(record(answered(GLUCOSE_METHOD, "Manual run", GLUCOSE_TYPED, 120, HBA1C_METHOD, "Device run", HBA1C_DEVICE, 5.5)), true, false);

        Map<String, Object> none = record(answered());
        for (String field : List.of("glucose_value", "glucose_manual", "hba1c_value", "hba1c_manual", "typed_in", "raised_reading"))
            assertFalse(none.containsKey(field), field);
    }

    // Avni's API gives a number as an integer, a decimal or a string, as the form saved it.
    @Test
    public void aCutOffReadingIsRaisedWhateverShapeItArrivesIn() {
        for (Object glucose : new Object[]{200, 200.0, "200"}) {
            Map<String, Object> record = record(answered(GLUCOSE_METHOD, "Device run", GLUCOSE_DEVICE, glucose));
            assertEquals(0, new BigDecimal("200").compareTo((BigDecimal) record.get("glucose_value")), String.valueOf(glucose));
            assertEquals(true, record.get("raised_reading"), String.valueOf(glucose));
        }
    }

    @Test
    public void unansweredQuestionsAreLeftOut() {
        Map<String, Object> record = record(answered());

        for (String field : List.of("height_cm", "weight_kg", "bmi", "glucose_value", "glucose_manual", "glucose_device_details",
                "hba1c_value", "hba1c_manual", "hba1c_device_details", "typed_in", "raised_reading"))
            assertFalse(record.containsKey(field), field);
        assertEquals("Diabetes Screening", record.get("form_name"));
    }

    private static void assertReading(Map<String, Object> record, String reading, String value, boolean typed) {
        assertEquals(new BigDecimal(value), record.get(reading + "_value"), reading);
        assertEquals(typed, record.get(reading + "_manual"), reading);
    }

    private static void assertNoReading(Map<String, Object> record, String reading) {
        assertFalse(record.containsKey(reading + "_value"), reading + "_value");
        assertFalse(record.containsKey(reading + "_manual"), reading + "_manual");
    }

    private static void assertTypedAndRaised(Map<String, Object> record, boolean typed, boolean raised) {
        assertEquals(typed, record.get("typed_in"), "typed_in");
        assertEquals(raised, record.get("raised_reading"), "raised_reading");
    }
}
