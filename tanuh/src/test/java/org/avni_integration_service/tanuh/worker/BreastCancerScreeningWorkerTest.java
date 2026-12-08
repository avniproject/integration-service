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
public class BreastCancerScreeningWorkerTest {
    static final String BREAST_CANCER_SCREENING_TYPE = "Breast Cancer Screening";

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
    private BreastCancerScreeningWorker worker;

    @BeforeEach
    public void setUp() {
        configure(List.of());
        encounters = new FakeAvniEncounterRepository(JOB_USER, Date.from(Instant.parse("2026-10-07T00:00:00Z")));
        worker = new BreastCancerScreeningWorker(encounters, subjects, dqs, errors, errorRecords, statuses, context, CLOCK, 10);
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

    private GeneralEncounter breastCancerScreening(String uuid) {
        return encounters.add(uuid, BREAST_CANCER_SCREENING_TYPE, Map.of("PS Height cm", 155, "PS Risk Class", "LOW RISK"));
    }

    private void dqsSays(DqsResult result) {
        when(dqs.submit(eq(DqsClient.BREAST_CANCER_SCREENING), anyMap())).thenReturn(result);
    }

    @Test
    public void aScreeningThatPassesIsMarkedQcPass() {
        GeneralEncounter s = breastCancerScreening("b1");
        dqsSays(passed());

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        assertEquals(List.of("b1"), encounters.patchedUuids);
        assertEquals(verdict("QC Pass"), encounters.patchBodies.get(0));
        ArgumentCaptor<Map<String, Object>> record = ArgumentCaptor.forClass(Map.class);
        InOrder order = inOrder(dqs);
        order.verify(dqs).submit(eq(DqsClient.REGISTRATION), anyMap());
        order.verify(dqs).submit(eq(DqsClient.BREAST_CANCER_SCREENING), record.capture());
        assertEquals("b1", record.getValue().get("record_id"));
        assertEquals(false, record.getValue().get("ai_risk_high"));
    }

    // ST-001, no visit time or one in the future, is the default breast_cancer_screening_qc_fail_rules; the oral list's QC-030 is not.
    @Test
    public void aFailedBreastCancerScreeningQcRuleMarksItQcFailAndNoOcshrAnswerIsWritten() {
        GeneralEncounter s = breastCancerScreening("b1");
        dqsSays(new DqsResult(200, true, List.of(), List.of(new RuleOutcome("ST-001", "fail"))));

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        assertEquals(verdict("QC Fail"), encounters.patchBodies.get(0));
    }

    @Test
    public void aFailedRuleNotInBreastCancerScreeningQcFailRulesPasses() {
        GeneralEncounter s = breastCancerScreening("b1");
        dqsSays(new DqsResult(200, true, List.of(), List.of(new RuleOutcome("ST-001", "pass"), new RuleOutcome("samvit-uat:BCS-001", "fail"))));

        worker.processScreening(s, true);

        assertEquals(verdict("QC Pass"), encounters.patchBodies.get(0));
    }

    @Test
    public void theRulesThatFailABreastCancerScreeningAreTheOrganisationsChoice() {
        configure(List.of(config("breast_cancer_screening_qc_fail_rules", "samvit-uat:BCS-001"), config("qc_fail_rules", "SL-001")));
        GeneralEncounter s = breastCancerScreening("b1");
        dqsSays(new DqsResult(200, true, List.of(), List.of(new RuleOutcome("SL-001", "fail"), new RuleOutcome("samvit-uat:BCS-001", "fail"))));

        worker.processScreening(s, true);

        assertEquals(verdict("QC Fail"), encounters.patchBodies.get(0));
    }

    @Test
    public void anUnreadableScreeningIsMarkedFail() {
        GeneralEncounter s = breastCancerScreening("b1");
        dqsSays(new DqsResult(422, false, List.of("error E: bad"), List.of()));

        worker.processScreening(s, true);

        assertEquals(verdict("QC Fail"), encounters.patchBodies.get(0));
    }

    @Test
    public void notCompletedVoidedOrAnotherTypeIsSkipped() {
        GeneralEncounter oral = encounters.add("s1", Map.of());
        GeneralEncounter voided = breastCancerScreening("b2");
        voided.setVoided(true);
        GeneralEncounter scheduled = breastCancerScreening("b3");
        scheduled.getProperties().remove("Encounter date time");

        for (GeneralEncounter s : List.of(oral, voided, scheduled))
            assertEquals(ScreeningOutcome.SKIPPED, worker.processScreening(s, true), s.getUuid());

        verifyNoInteractions(dqs);
        assertTrue(encounters.patchBodies.isEmpty());
    }

    @Test
    public void lastChangedByTheJobOrAnOpenErrorRecordOrADeletedPatientIsSkipped() {
        GeneralEncounter written = breastCancerScreening("b1");
        encounters.touch(written, JOB_USER);
        GeneralEncounter waiting = breastCancerScreening("b2");
        when(errorRecords.findByAvniEntityTypeAndEntityId(AvniEntityType.GeneralEncounter, "b2")).thenReturn(new ErrorRecord());
        GeneralEncounter orphan = breastCancerScreening("b3");
        when(subjects.getSubjectOrThrow("patient-of-b3")).thenReturn(patient(true));

        for (GeneralEncounter s : List.of(written, waiting, orphan))
            assertEquals(ScreeningOutcome.SKIPPED, worker.processScreening(s, true), s.getUuid());

        verifyNoInteractions(dqs);
    }

    @Test
    public void aScreeningChangedWhileBeingCheckedIsNotWritten() {
        GeneralEncounter s = breastCancerScreening("b1");
        when(dqs.submit(eq(DqsClient.BREAST_CANCER_SCREENING), anyMap())).thenAnswer(invocation -> {
            encounters.workerEdits("b1");
            return passed();
        });

        assertEquals(ScreeningOutcome.CHANGED, worker.processScreening(s, true));

        assertTrue(encounters.patchBodies.isEmpty());
    }

    @Test
    public void aDataQualityFailureWritesNothingAndWaitsForARetry() {
        GeneralEncounter s = breastCancerScreening("b1");
        when(dqs.submit(eq(DqsClient.BREAST_CANCER_SCREENING), anyMap())).thenThrow(new DqsException("DQS has no route for breast_cancer_screening b1 (404)"));

        assertEquals(ScreeningOutcome.FAILED, worker.processScreening(s, true));

        assertTrue(encounters.patchBodies.isEmpty());
        verify(errors).errorOccurred("b1", "DataQualityCallFailed", "DqsException: DQS has no route for breast_cancer_screening b1 (404)");
    }

    @Test
    public void processNewReadsBreastCancerScreeningsFromTheirOwnCursor() {
        IntegratingEntityStatus cursor = new IntegratingEntityStatus();
        cursor.setReadUptoDateTime(Date.from(Instant.parse("2026-10-01T00:00:00Z")));
        when(statuses.find(BreastCancerScreeningWorker.CURSOR_ENTITY_TYPE)).thenReturn(cursor);
        encounters.add("s1", Map.of());
        breastCancerScreening("b1");
        dqsSays(passed());

        worker.processNew();

        assertEquals(List.of("b1"), encounters.patchedUuids);
        verify(statuses, never()).find("TanuhOralScreening");
    }

    @Test
    public void withTheCheckOffBreastCancerScreeningsAreNotRead() {
        configure(List.of(config("dqs_enabled", "false")));
        GeneralEncounter s = breastCancerScreening("b1");

        worker.processNew();
        assertEquals(ScreeningOutcome.SKIPPED, worker.processScreening(s, false));

        verifyNoInteractions(statuses, dqs);
        assertEquals(0, encounters.listCalls);
    }

    @Test
    public void anOrganisationWithoutBreastCancerScreeningRowsHasNoBreastCancerScreeningsRead() {
        context.setConcepts(TanuhConceptsFixture.editedBy(rows -> {
            rows.removeIf(row -> TanuhConcepts.BREAST_CANCER_SCREENING_CONCEPTS.stream().anyMatch(concept -> concept.key().equals(row.key())));
            return rows;
        }));
        GeneralEncounter s = breastCancerScreening("b1");

        worker.processNew();

        assertFalse(worker.isBreastCancerScreening(s));
        assertEquals(ScreeningOutcome.SKIPPED, worker.processScreening(s, true));
        verifyNoInteractions(statuses, dqs);
    }
}
