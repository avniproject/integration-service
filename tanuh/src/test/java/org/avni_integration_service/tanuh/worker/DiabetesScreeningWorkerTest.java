package org.avni_integration_service.tanuh.worker;

import org.avni_integration_service.avni.domain.GeneralEncounter;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.avni.repository.AvniSubjectRepository;
import org.avni_integration_service.integration_data.domain.AvniEntityType;
import org.avni_integration_service.integration_data.domain.IntegratingEntityStatus;
import org.avni_integration_service.integration_data.domain.IntegrationSystem;
import org.avni_integration_service.integration_data.domain.config.IntegrationSystemConfig;
import org.avni_integration_service.integration_data.domain.config.IntegrationSystemConfigCollection;
import org.avni_integration_service.integration_data.domain.error.ErrorRecord;
import org.avni_integration_service.integration_data.repository.ErrorRecordRepository;
import org.avni_integration_service.integration_data.repository.IntegratingEntityStatusRepository;
import org.avni_integration_service.tanuh.config.TanuhConfig;
import org.avni_integration_service.tanuh.config.TanuhContextProvider;
import org.avni_integration_service.tanuh.domain.TanuhConcepts;
import org.avni_integration_service.tanuh.domain.TanuhConceptsFixture;
import org.avni_integration_service.tanuh.dqs.DqsClient;
import org.avni_integration_service.tanuh.dqs.DqsException;
import org.avni_integration_service.tanuh.dqs.DqsResult;
import org.avni_integration_service.tanuh.dqs.DqsResult.RuleOutcome;
import org.avni_integration_service.tanuh.service.TanuhErrorService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.avni_integration_service.tanuh.worker.ProcessScreeningTest.CLOCK;
import static org.avni_integration_service.tanuh.worker.ProcessScreeningTest.JOB_USER;
import static org.avni_integration_service.tanuh.worker.ProcessScreeningTest.verdict;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class DiabetesScreeningWorkerTest {
    static final String DIABETES_SCREENING_TYPE = "Diabetes Screening";
    static final String TYPE_1_DIABETES_SCREENING_TYPE = "Type 1 Diabetes Screening";

    @Mock
    private AvniSubjectRepository subjects;
    @Mock
    private DqsClient dqs;
    @Mock
    private TanuhErrorService errors;
    @Mock
    private ErrorRecordRepository errorRecords;
    @Mock
    private IntegratingEntityStatusRepository statuses;
    private final TanuhContextProvider context = new TanuhContextProvider();
    private FakeAvniEncounterRepository encounters;
    private DiabetesScreeningWorker worker;

    @BeforeEach
    public void setUp() {
        configure(List.of());
        encounters = new FakeAvniEncounterRepository(JOB_USER, Date.from(Instant.parse("2026-10-07T00:00:00Z")));
        worker = new DiabetesScreeningWorker(encounters, subjects, dqs, errors, errorRecords, statuses, context, CLOCK, 10);
        lenient().when(subjects.getSubjectOrThrow(anyString())).thenReturn(patient(false));
        lenient().when(dqs.submit(eq(DqsClient.REGISTRATION), anyMap())).thenReturn(passed());
    }

    @AfterEach
    public void tearDown() {
        TanuhContextProvider.clear();
    }

    private void configure(List<IntegrationSystemConfig> extra) {
        List<IntegrationSystemConfig> configs = new ArrayList<>(extra);
        configs.add(config("avni_user", JOB_USER));
        IntegrationSystem system = new IntegrationSystem();
        system.setId(15);
        ReflectionTestUtils.setField(system, "name", "tanuh_uat_local");
        context.set(new TanuhConfig(new IntegrationSystemConfigCollection(configs), system));
        context.setConcepts(TanuhConceptsFixture.defaults());
    }

    private static IntegrationSystemConfig config(String key, String value) {
        IntegrationSystemConfig config = new IntegrationSystemConfig();
        config.setKey(key);
        config.setValue(value);
        return config;
    }

    private static Subject patient(boolean voided) {
        Subject subject = new Subject();
        subject.setVoided(voided);
        return subject;
    }

    static DqsResult passed() {
        return new DqsResult(200, true, List.of(), List.of(new RuleOutcome("ST-001", "pass"), new RuleOutcome("SL-001", "pass")));
    }

    private GeneralEncounter diabetesScreening(String uuid) {
        return encounters.add(uuid, DIABETES_SCREENING_TYPE,
                Map.of("Blood Glucose capture method", "Device run", "Blood Glucose value from device", 145));
    }

    private GeneralEncounter type1DiabetesScreening(String uuid) {
        return encounters.add(uuid, TYPE_1_DIABETES_SCREENING_TYPE,
                Map.of("HbA1c capture method", "Manual run", "HbA1c value entered manually", 6.8));
    }

    private void dqsSays(DqsResult result) {
        when(dqs.submit(eq(DqsClient.DIABETES_SCREENING), anyMap())).thenReturn(result);
    }

    // Both read positions, as the setup script creates them. An unstubbed one is null, which the walker refuses.
    private void bothCursorsAt(String utc) {
        IntegratingEntityStatus diabetes = new IntegratingEntityStatus();
        diabetes.setReadUptoDateTime(Date.from(Instant.parse(utc)));
        IntegratingEntityStatus type1 = new IntegratingEntityStatus();
        type1.setReadUptoDateTime(Date.from(Instant.parse(utc)));
        lenient().when(statuses.find(DiabetesScreeningWorker.CURSOR_ENTITY_TYPE)).thenReturn(diabetes);
        lenient().when(statuses.find(DiabetesScreeningWorker.TYPE_1_CURSOR_ENTITY_TYPE)).thenReturn(type1);
    }

    @Test
    public void aScreeningThatPassesIsMarkedQcPass() {
        GeneralEncounter s = diabetesScreening("d1");
        dqsSays(passed());

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        assertEquals(List.of("d1"), encounters.patchedUuids);
        assertEquals(verdict("QC Pass"), encounters.patchBodies.get(0));
        ArgumentCaptor<Map<String, Object>> record = ArgumentCaptor.forClass(Map.class);
        InOrder order = inOrder(dqs);
        order.verify(dqs).submit(eq(DqsClient.REGISTRATION), anyMap());
        order.verify(dqs).submit(eq(DqsClient.DIABETES_SCREENING), record.capture());
        assertEquals("d1", record.getValue().get("record_id"));
        assertEquals("Diabetes Screening", record.getValue().get("form_name"));
        assertEquals(false, record.getValue().get("typed_in"));
    }

    @Test
    public void aType1ScreeningIsSentWithItsOwnFormName() {
        GeneralEncounter s = type1DiabetesScreening("t1");
        dqsSays(passed());

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        ArgumentCaptor<Map<String, Object>> record = ArgumentCaptor.forClass(Map.class);
        verify(dqs).submit(eq(DqsClient.DIABETES_SCREENING), record.capture());
        assertEquals("Type 1 Diabetes Screening", record.getValue().get("form_name"));
        assertEquals(true, record.getValue().get("typed_in"));
        assertEquals(true, record.getValue().get("raised_reading"));
        assertEquals(verdict("QC Pass"), encounters.patchBodies.get(0));
    }

    // ST-001, no visit time or one in the future, is the default diabetes_screening_qc_fail_rules; the oral list's QC-030 is not.
    @Test
    public void aFailedDiabetesScreeningQcRuleMarksItQcFailAndNoOcshrAnswerIsWritten() {
        GeneralEncounter s = diabetesScreening("d1");
        dqsSays(new DqsResult(200, true, List.of(), List.of(new RuleOutcome("ST-001", "fail"))));

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        assertEquals(verdict("QC Fail"), encounters.patchBodies.get(0));
    }

    @Test
    public void aFailedRuleNotInDiabetesScreeningQcFailRulesPasses() {
        GeneralEncounter s = diabetesScreening("d1");
        dqsSays(new DqsResult(200, true, List.of(), List.of(new RuleOutcome("ST-001", "pass"), new RuleOutcome("SL-001", "fail"),
                new RuleOutcome("samvit-uat:DIAB-001", "fail"))));

        worker.processScreening(s, true);

        assertEquals(verdict("QC Pass"), encounters.patchBodies.get(0));
    }

    @Test
    public void theRulesThatFailADiabetesScreeningAreTheOrganisationsChoice() {
        configure(List.of(config("diabetes_screening_qc_fail_rules", "samvit-uat:DIAB-001"),
                config("breast_cancer_screening_qc_fail_rules", "SL-001"), config("qc_fail_rules", "SL-001")));
        GeneralEncounter s = diabetesScreening("d1");
        dqsSays(new DqsResult(200, true, List.of(), List.of(new RuleOutcome("SL-001", "fail"), new RuleOutcome("samvit-uat:DIAB-001", "fail"))));

        worker.processScreening(s, true);

        assertEquals(verdict("QC Fail"), encounters.patchBodies.get(0));
    }

    @Test
    public void anUnreadableScreeningIsMarkedFail() {
        GeneralEncounter s = diabetesScreening("d1");
        dqsSays(new DqsResult(422, false, List.of("error E: bad"), List.of()));

        worker.processScreening(s, true);

        assertEquals(verdict("QC Fail"), encounters.patchBodies.get(0));
    }

    @Test
    public void notCompletedVoidedOrAnotherTypeIsSkipped() {
        GeneralEncounter oral = encounters.add("s1", Map.of());
        GeneralEncounter breast = encounters.add("b1", BreastCancerScreeningWorkerTest.BREAST_CANCER_SCREENING_TYPE, Map.of());
        GeneralEncounter voided = diabetesScreening("d2");
        voided.setVoided(true);
        GeneralEncounter scheduled = type1DiabetesScreening("t3");
        scheduled.getProperties().remove("Encounter date time");

        for (GeneralEncounter s : List.of(oral, breast, voided, scheduled))
            assertEquals(ScreeningOutcome.SKIPPED, worker.processScreening(s, true), s.getUuid());

        verifyNoInteractions(dqs);
        assertTrue(encounters.patchBodies.isEmpty());
    }

    @Test
    public void lastChangedByTheJobOrAnOpenErrorRecordOrADeletedPatientIsSkipped() {
        GeneralEncounter written = diabetesScreening("d1");
        encounters.touch(written, JOB_USER);
        GeneralEncounter waiting = diabetesScreening("d2");
        when(errorRecords.findByAvniEntityTypeAndEntityId(AvniEntityType.GeneralEncounter, "d2")).thenReturn(new ErrorRecord());
        GeneralEncounter orphan = type1DiabetesScreening("t3");
        when(subjects.getSubjectOrThrow("patient-of-t3")).thenReturn(patient(true));

        for (GeneralEncounter s : List.of(written, waiting, orphan))
            assertEquals(ScreeningOutcome.SKIPPED, worker.processScreening(s, true), s.getUuid());

        verifyNoInteractions(dqs);
    }

    @Test
    public void aScreeningChangedWhileBeingCheckedIsNotWritten() {
        GeneralEncounter s = diabetesScreening("d1");
        when(dqs.submit(eq(DqsClient.DIABETES_SCREENING), anyMap())).thenAnswer(invocation -> {
            encounters.workerEdits("d1");
            return passed();
        });

        assertEquals(ScreeningOutcome.CHANGED, worker.processScreening(s, true));

        assertTrue(encounters.patchBodies.isEmpty());
    }

    @Test
    public void aDataQualityFailureWritesNothingAndWaitsForARetry() {
        GeneralEncounter s = diabetesScreening("d1");
        when(dqs.submit(eq(DqsClient.DIABETES_SCREENING), anyMap())).thenThrow(new DqsException("DQS has no route for diabetes_screening d1 (404)"));

        assertEquals(ScreeningOutcome.FAILED, worker.processScreening(s, true));

        assertTrue(encounters.patchBodies.isEmpty());
        verify(errors).errorOccurred("d1", "DataQualityCallFailed", "DqsException: DQS has no route for diabetes_screening d1 (404)");
    }

    @Test
    public void eachFormIsReadFromItsOwnCursor() {
        bothCursorsAt("2026-10-01T00:00:00Z");
        encounters.add("s1", Map.of());
        encounters.add("b1", BreastCancerScreeningWorkerTest.BREAST_CANCER_SCREENING_TYPE, Map.of());
        diabetesScreening("d1");
        type1DiabetesScreening("t1");
        dqsSays(passed());

        worker.processNew();

        assertEquals(List.of("d1", "t1"), encounters.patchedUuids);
        verify(statuses, atLeastOnce()).find(DiabetesScreeningWorker.CURSOR_ENTITY_TYPE);
        verify(statuses, atLeastOnce()).find(DiabetesScreeningWorker.TYPE_1_CURSOR_ENTITY_TYPE);
        verify(statuses, never()).find("TanuhOralScreening");
        verify(statuses, never()).find(BreastCancerScreeningWorker.CURSOR_ENTITY_TYPE);
    }

    // The setup script was not run for one form: the other is still read, and the run is still reported failed.
    @Test
    public void aFaultReadingOneFormStillReadsTheOther() {
        IntegratingEntityStatus type1 = new IntegratingEntityStatus();
        type1.setReadUptoDateTime(Date.from(Instant.parse("2026-10-01T00:00:00Z")));
        when(statuses.find(DiabetesScreeningWorker.CURSOR_ENTITY_TYPE)).thenReturn(null);
        when(statuses.find(DiabetesScreeningWorker.TYPE_1_CURSOR_ENTITY_TYPE)).thenReturn(type1);
        diabetesScreening("d1");
        type1DiabetesScreening("t1");
        dqsSays(passed());

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> worker.processNew());

        assertTrue(e.getMessage().contains("No TanuhDiabetesScreening cursor row"), e.getMessage());
        assertEquals(List.of("t1"), encounters.patchedUuids);
    }

    @Test
    public void aFaultOnBothFormsReportsTheFirstWithTheSecondAttached() {
        when(statuses.find(DiabetesScreeningWorker.CURSOR_ENTITY_TYPE)).thenReturn(null);
        when(statuses.find(DiabetesScreeningWorker.TYPE_1_CURSOR_ENTITY_TYPE)).thenReturn(null);

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> worker.processNew());

        assertTrue(e.getMessage().contains("No TanuhDiabetesScreening cursor row"), e.getMessage());
        assertEquals(1, e.getSuppressed().length);
        assertTrue(e.getSuppressed()[0].getMessage().contains("No TanuhType1DiabetesScreening cursor row"), e.getSuppressed()[0].getMessage());
    }

    @Test
    public void withTheCheckOffDiabetesScreeningsAreNotRead() {
        configure(List.of(config("dqs_enabled", "false")));
        GeneralEncounter s = diabetesScreening("d1");

        worker.processNew();
        assertEquals(ScreeningOutcome.SKIPPED, worker.processScreening(s, false));

        verifyNoInteractions(statuses, dqs);
        assertEquals(0, encounters.listCalls);
    }

    @Test
    public void anOrganisationWithoutDiabetesScreeningRowsHasNoDiabetesScreeningsRead() {
        context.setConcepts(TanuhConceptsFixture.editedBy(rows -> {
            rows.removeIf(row -> TanuhConcepts.DIABETES_SCREENING_CONCEPTS.stream().anyMatch(concept -> concept.key().equals(row.key())));
            return rows;
        }));
        GeneralEncounter s = diabetesScreening("d1");
        GeneralEncounter t = type1DiabetesScreening("t1");

        worker.processNew();

        assertFalse(worker.isDiabetesScreening(s));
        assertFalse(worker.isDiabetesScreening(t));
        assertEquals(ScreeningOutcome.SKIPPED, worker.processScreening(s, true));
        verifyNoInteractions(statuses, dqs);
    }
}
