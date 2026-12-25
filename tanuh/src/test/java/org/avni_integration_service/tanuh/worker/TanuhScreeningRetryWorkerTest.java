package org.avni_integration_service.tanuh.worker;

import org.avni_integration_service.tanuh.domain.TanuhConceptsFixture;
import org.avni_integration_service.avni.domain.GeneralEncounter;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.avni.repository.AvniSubjectRepository;
import org.avni_integration_service.integration_data.domain.AvniEntityType;
import org.avni_integration_service.integration_data.domain.IntegrationSystem;
import org.avni_integration_service.integration_data.domain.config.IntegrationSystemConfig;
import org.avni_integration_service.integration_data.domain.config.IntegrationSystemConfigCollection;
import org.avni_integration_service.integration_data.domain.error.ErrorRecord;
import org.avni_integration_service.integration_data.domain.error.ErrorType;
import org.avni_integration_service.integration_data.domain.error.ErrorTypeFollowUpStep;
import org.avni_integration_service.integration_data.repository.ErrorRecordRepository;
import org.avni_integration_service.integration_data.repository.IntegratingEntityStatusRepository;
import org.avni_integration_service.tanuh.config.TanuhConfig;
import org.avni_integration_service.tanuh.config.TanuhContextProvider;
import org.avni_integration_service.tanuh.domain.TanuhConcepts;
import org.avni_integration_service.tanuh.dqs.DqsClient;
import org.avni_integration_service.tanuh.dqs.DqsException;
import org.avni_integration_service.tanuh.model.HighRiskModelClient;
import org.avni_integration_service.tanuh.model.HighRiskModelException;
import org.avni_integration_service.tanuh.model.Submission;
import org.avni_integration_service.tanuh.service.TanuhAlerts;
import org.avni_integration_service.tanuh.service.TanuhErrorService;
import org.avni_integration_service.tanuh.service.TanuhPhotoDownloader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class TanuhScreeningRetryWorkerTest {
    static final String JOB_USER = "integration@tanuh_uat_local";
    static final String PHOTOS = "Take photos of all lesions and 1 photo without lesion";
    static final String CONFLICT = "{\"error\":\"CASE_EXISTS_WITH_DIFFERENT_MANIFEST\",\"case_id\":\"s1\"}";

    @Mock
    private AvniSubjectRepository subjects;
    @Mock
    private TanuhPhotoDownloader downloader;
    @Mock
    private HighRiskModelClient model;
    @Mock
    private DqsClient dqs;
    @Mock
    private TanuhErrorService errors;
    @Mock
    private TanuhAlerts alerts;
    @Mock
    private ErrorRecordRepository errorRecords;
    @Mock
    private IntegratingEntityStatusRepository statuses;
    private final TanuhContextProvider context = new TanuhContextProvider();
    private FakeAvniEncounterRepository encounters;
    private final FakeSentScreenings sent = new FakeSentScreenings();
    private TanuhScreeningRetryWorker retryWorker;
    private BreastCancerScreeningWorker breastCancerScreeningWorker;
    private DiabetesScreeningWorker diabetesScreeningWorker;

    @BeforeEach
    public void setUp() throws Exception {
        // The patient's registration goes ahead of every screening; the service stores it and the tests leave it be.
        lenient().when(dqs.submit(eq(DqsClient.REGISTRATION), anyMap())).thenReturn(ProcessScreeningTest.passed());
        // This class pins the blocking mode, where a QC Fail keeps a screening from the model; notBlocking() lifts it.
        context.set(config(true));
        context.setConcepts(TanuhConceptsFixture.defaults());
        encounters = new FakeAvniEncounterRepository(JOB_USER, Date.from(Instant.parse("2026-10-07T00:00:00Z")));
        OralScreeningWorker worker = new OralScreeningWorker(encounters, subjects, dqs, downloader, model, errors, alerts, sent, errorRecords,
                statuses, context, ProcessScreeningTest.CLOCK, 10);
        breastCancerScreeningWorker = new BreastCancerScreeningWorker(encounters, subjects, dqs, errors, errorRecords, statuses, context, ProcessScreeningTest.CLOCK, 10);
        diabetesScreeningWorker = new DiabetesScreeningWorker(encounters, subjects, dqs, errors, errorRecords, statuses, context, ProcessScreeningTest.CLOCK, 10);
        retryWorker = new TanuhScreeningRetryWorker(errorRecords, encounters, worker, breastCancerScreeningWorker, diabetesScreeningWorker, errors, context);
        lenient().when(subjects.getSubjectOrThrow(anyString())).thenReturn(patient(false));
        // Tanuh's model service takes every screening unless a test says otherwise.
        lenient().when(model.submit(anyString(), anyList(), any())).thenReturn(new Submission(Submission.Outcome.ACCEPTED, "{}"));
    }

    @AfterEach
    public void tearDown() {
        TanuhContextProvider.clear();
    }

    private static TanuhConfig config(boolean qcBlocksModel) {
        return config(qcBlocksModel, true);
    }

    private static TanuhConfig config(boolean qcBlocksModel, boolean checkOn) {
        IntegrationSystemConfig user = new IntegrationSystemConfig();
        user.setKey("avni_user");
        user.setValue(JOB_USER);
        IntegrationSystemConfig highRiskUser = new IntegrationSystemConfig();
        highRiskUser.setKey("high_risk_avni_user");
        highRiskUser.setValue(ProcessScreeningTest.HIGH_RISK_USER);
        IntegrationSystem system = new IntegrationSystem();
        system.setId(15);
        ReflectionTestUtils.setField(system, "name", "tanuh_uat_local");
        List<IntegrationSystemConfig> rows = new ArrayList<>(List.of(user, highRiskUser));
        if (qcBlocksModel) rows.add(ProcessScreeningTest.qcBlocksModel());
        if (!checkOn) {
            IntegrationSystemConfig off = new IntegrationSystemConfig();
            off.setKey("dqs_enabled");
            off.setValue("false");
            rows.add(off);
        }
        return new TanuhConfig(new IntegrationSystemConfigCollection(rows), system);
    }

    // The data quality check switched off (dqs_enabled false), not blocking.
    private void checkOff() {
        context.set(config(false, false));
    }

    // The organisation's settings without the qc_blocks_model row, so a QC Fail no longer keeps a screening from the model.
    private void notBlocking() {
        context.set(config(false));
    }

    private static Subject patient(boolean voided) {
        Subject subject = new Subject();
        subject.setVoided(voided);
        return subject;
    }

    private static List<Map<String, Object>> photoRows(String uuid, String suspicious) {
        Map<String, Object> row = new HashMap<>();
        row.put("Oral Image", "https://s3.ap-south-1.amazonaws.com/prod-user-media/tanuh_uat/" + uuid + "-0.jpg");
        row.put("Suspicious Lesion?", suspicious);
        return List.of(row);
    }

    private GeneralEncounter screening(String uuid, String suspicious) {
        return encounters.add(uuid, Map.of(PHOTOS, photoRows(uuid, suspicious)));
    }

    private static ErrorRecord waiting(String uuid, ErrorTypeFollowUpStep followUpStep) {
        return waiting(uuid, followUpStep, TanuhErrorService.MODEL_CALL_FAILED);
    }

    private static ErrorRecord waiting(String uuid, ErrorTypeFollowUpStep followUpStep, String errorTypeName) {
        ErrorType type = new ErrorType();
        type.setName(errorTypeName);
        type.setFollowUpStep(followUpStep);
        ErrorRecord record = new ErrorRecord();
        record.setAvniEntityType(AvniEntityType.GeneralEncounter);
        record.setEntityId(uuid);
        record.addErrorLog(type, "HighRiskModelException: model down", null);
        return record;
    }

    private void waitingAre(ErrorRecord... records) {
        when(errorRecords.getProcessableErrorRecords()).thenReturn(List.of(records));
    }

    private void dqsPasses() {
        when(dqs.submit(eq(DqsClient.ORAL_SCREENING), any(Supplier.class))).thenReturn(ProcessScreeningTest.passed());
    }

    // Sent while the data quality service was down: OCSHR Call Made Yes and no verdict, then changed last by this user.
    private void sentWithoutAVerdict(String uuid, String lastChangedBy) {
        GeneralEncounter s = screening(uuid, "No");
        s.addObservation("OCSHR Call Made", "Yes");
        encounters.touch(s, lastChangedBy);
        sent.attempt(uuid, List.of("s3://prod-user-media/tanuh_uat/" + uuid + "-0.jpg"));
        sent.answer(uuid, TanuhConcepts.Concept.YES);
    }

    @Test
    public void aDeletedScreeningStopsWaitingWithoutASend() {
        screening("s1", "No").setVoided(true);
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords).delete(record);
        verifyNoInteractions(dqs, model);
        assertTrue(encounters.patchedUuids.isEmpty());
    }

    // The job wrote its verdict and OCSHR Call Made, as when its record's delete failed. Without the verdict it would owe
    // its check (owesQualityCheck), as one sent while the data quality service was down does.
    @Test
    public void aScreeningTheJobAlreadyWroteStopsWaitingWithoutASend() {
        GeneralEncounter s = screening("s1", "No");
        s.addObservation("QC status", "QC Pass");
        s.addObservation("OCSHR Call Made", "Yes");
        encounters.touch(s, JOB_USER);
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords).delete(record);
        verifyNoInteractions(dqs, model);
    }

    // A screening that kept failing because a photo is a bare file name, as a phone leaves it when its upload did not
    // finish, stops waiting on its retry: it is marked QC Fail without anything going to the service, and OCSHR Call
    // Made is left for the edit that brings the photo.
    @Test
    public void aScreeningWaitingWithAPhotoNotUploadedFailsQcAndStopsWaiting() {
        Map<String, Object> bare = new HashMap<>();
        bare.put("Oral Image", "0f3c2b1a-9d8e-4c7b-a6f5-e4d3c2b1a090.jpg");
        bare.put("Suspicious Lesion?", "No");
        encounters.add("s1", Map.of(PHOTOS, List.of(bare)));
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.SCREENING_PROCESSING_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords).delete(record);
        assertEquals(List.of(Map.of("QC status", "QC Fail", "QC check time", ProcessScreeningTest.CHECK_TIME)), encounters.patchBodies);
        verifyNoInteractions(dqs, downloader, model, errors);
        verify(alerts).screeningNeedsAPerson("s1", TanuhAlerts.Reason.PHOTO_NOT_UPLOADED, "photo 1");
    }

    // The job already marked it QC Fail for a photo not uploaded, so the retry takes the hand-over path: there is nothing
    // to hand over, and it stops waiting without OCSHR Call Made being written.
    @Test
    public void aScreeningTheJobMarkedQcFailForAPhotoNotUploadedStopsWaitingWithoutANo() {
        Map<String, Object> bare = new HashMap<>();
        bare.put("Oral Image", "0f3c2b1a-9d8e-4c7b-a6f5-e4d3c2b1a090.jpg");
        bare.put("Suspicious Lesion?", "No");
        GeneralEncounter s = encounters.add("s1", Map.of(PHOTOS, List.of(bare), "QC status", "QC Fail"));
        encounters.touch(s, JOB_USER);
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.SCREENING_PROCESSING_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords).delete(record);
        assertTrue(encounters.patchBodies.isEmpty());
        verifyNoInteractions(dqs, model, alerts);
    }

    // While a QC Fail does not keep a screening from the model, one the job marked QC Fail whose hand-over failed is
    // handed over by the retry, without a second check.
    @Test
    public void aFailedQcScreeningWhoseHandOverFailedIsHandedOverByTheRetry() throws Exception {
        notBlocking();
        GeneralEncounter s = screening("s1", "No");
        s.addObservation("QC status", "QC Fail");
        encounters.touch(s, JOB_USER);
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(model).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
        assertEquals(List.of(ProcessScreeningTest.callMade("Yes")), encounters.patchBodies);
        verify(errorRecords).delete(record);
        verifyNoInteractions(dqs);
    }

    // The job's QC Fail for a photo not yet uploaded is not a decision on the hand-over, whatever the setting.
    @Test
    public void aQcFailForAPhotoNotUploadedStopsWaitingWithoutANoWhenNotBlocking() {
        notBlocking();
        Map<String, Object> bare = new HashMap<>();
        bare.put("Oral Image", "0f3c2b1a-9d8e-4c7b-a6f5-e4d3c2b1a090.jpg");
        bare.put("Suspicious Lesion?", "No");
        GeneralEncounter s = encounters.add("s1", Map.of(PHOTOS, List.of(bare), "QC status", "QC Fail"));
        encounters.touch(s, JOB_USER);
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.SCREENING_PROCESSING_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords).delete(record);
        assertTrue(encounters.patchBodies.isEmpty());
        verifyNoInteractions(dqs, model, alerts);
    }

    // The main job sent it while the data quality service was down, and wrote OCSHR Call Made last. The verdict it owes
    // is written now, and it is not sent again.
    @Test
    public void theRetryWritesTheOwedVerdictOnAScreeningTheJobSentWithoutOne() {
        notBlocking();
        sentWithoutAVerdict("s1", JOB_USER);
        dqsPasses();
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        assertEquals(List.of(ProcessScreeningTest.verdict("QC Pass")), encounters.patchBodies);
        verifyNoInteractions(model);
        verify(errorRecords).delete(record);
    }

    // Tanuh's model usually writes its result before the retry runs, so the screening was changed last by Tanuh's user.
    @Test
    public void theOwedCheckRunsEvenAfterTheModelWroteItsResult() {
        notBlocking();
        sentWithoutAVerdict("s1", ProcessScreeningTest.HIGH_RISK_USER);
        dqsPasses();
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        assertEquals(List.of(ProcessScreeningTest.verdict("QC Pass")), encounters.patchBodies);
        verifyNoInteractions(model);
        verify(errorRecords).delete(record);
    }

    @Test
    public void aCheckStillOwedKeepsWaitingWithoutASecondSend() {
        notBlocking();
        sentWithoutAVerdict("s1", JOB_USER);
        when(dqs.submit(eq(DqsClient.ORAL_SCREENING), any(Supplier.class))).thenThrow(new DqsException("DQS at dqs did not answer"));
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertFalse(retryWorker.processWaiting());

        verifyNoInteractions(model);
        assertTrue(encounters.patchBodies.isEmpty());
        verify(errorRecords, never()).delete(any(ErrorRecord.class));
        verify(errors).errorOccurred("s1", TanuhErrorService.DATA_QUALITY_CALL_FAILED, "DqsException: DQS at dqs did not answer");
    }

    // The main job met both outages: nothing was written to the screening, and its send is on record with no answer.
    @Test
    public void anOutageAndAFailedSendAreBothRetriedWithOneSend() throws Exception {
        notBlocking();
        screening("s1", "No");
        sent.attempt("s1", List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg"));
        when(dqs.submit(eq(DqsClient.ORAL_SCREENING), any(Supplier.class))).thenReturn(ProcessScreeningTest.failedRule());
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        assertEquals(List.of(ProcessScreeningTest.verdict("QC Fail"), ProcessScreeningTest.callMade("Yes")), encounters.patchBodies);
        verify(model, times(1)).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
        verify(errorRecords).delete(record);
    }

    // Switching qc_blocks_model back to true does not drop a check a screening still owes.
    @Test
    public void anOwedCheckStillRunsAfterTheSettingGoesBackToBlocking() {
        sentWithoutAVerdict("s1", JOB_USER);
        dqsPasses();
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        assertEquals(List.of(ProcessScreeningTest.verdict("QC Pass")), encounters.patchBodies);
        verifyNoInteractions(model);
        verify(errorRecords).delete(record);
    }

    // Switching the check off keeps a check still owed, as a breast cancer screening's is kept: the main job's read
    // position has moved past the screening, so settling its record would leave it unchecked once the check is back on.
    @Test
    public void anOwedCheckKeepsWaitingWhileTheCheckIsOff() {
        checkOff();
        sentWithoutAVerdict("s1", JOB_USER);
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords, never()).delete(any(ErrorRecord.class));
        verifyNoInteractions(dqs, model);
        assertTrue(encounters.patchBodies.isEmpty());
    }

    @Test
    public void anOwedCheckKeepsWaitingWhileTheCheckIsOffAfterTheModelWroteItsResult() {
        checkOff();
        sentWithoutAVerdict("s1", ProcessScreeningTest.HIGH_RISK_USER);
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords, never()).delete(any(ErrorRecord.class));
        verifyNoInteractions(dqs, model);
        assertTrue(encounters.patchBodies.isEmpty());
    }

    @Test
    public void anOwedCheckKeptWhileTheCheckWasOffRunsOnceItIsBackOn() {
        checkOff();
        sentWithoutAVerdict("s1", JOB_USER);
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);
        assertTrue(retryWorker.processWaiting());

        notBlocking();
        dqsPasses();
        assertTrue(retryWorker.processWaiting());

        assertEquals(List.of(ProcessScreeningTest.verdict("QC Pass")), encounters.patchBodies);
        verifyNoInteractions(model);
        verify(errorRecords).delete(record);
    }

    // Only a record of an outage keeps waiting. With the check off no screening has a verdict, so a send that failed
    // while it was off is handed over and settled as before.
    @Test
    public void aSendThatFailedWhileTheCheckIsOffIsHandedOverAndSettled() throws Exception {
        checkOff();
        screening("s1", "No");
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        assertEquals(List.of(ProcessScreeningTest.callMade("Yes")), encounters.patchBodies);
        verify(model, times(1)).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
        verify(errorRecords).delete(record);
        verifyNoInteractions(dqs);
    }

    // Both outages, then the check switched off: the send it still waits for goes now, once, and the record keeps
    // waiting for the check.
    @Test
    public void anOwedSendGoesWhileTheCheckIsOffAndTheRecordKeepsWaitingForTheCheck() throws Exception {
        checkOff();
        screening("s1", "No");
        sent.attempt("s1", List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg"));
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        assertEquals(List.of(ProcessScreeningTest.callMade("Yes")), encounters.patchBodies);
        verify(model, times(1)).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
        verify(errorRecords, never()).delete(any(ErrorRecord.class));
        verifyNoInteractions(dqs);
    }

    @Test
    public void anOwedSendThatStillFailsWhileTheCheckIsOffReportsFailure() throws Exception {
        checkOff();
        screening("s1", "No");
        sent.attempt("s1", List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg"));
        doThrow(new HighRiskModelException("model down")).when(model).submit(any(), anyList(), any());
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertFalse(retryWorker.processWaiting());

        verify(errors).errorOccurred("s1", TanuhErrorService.MODEL_CALL_FAILED, "HighRiskModelException: model down");
        verify(errorRecords, never()).delete(any(ErrorRecord.class));
    }

    @Test
    public void aScreeningNoLongerOnTheServerStopsWaiting() {
        ErrorRecord record = waiting("gone", ErrorTypeFollowUpStep.Process);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords).delete(record);
        verifyNoInteractions(dqs, model);
    }

    @Test
    public void aCheckedRetryWritesTheVerdictAndStopsWaiting() throws Exception {
        screening("s1", "No");
        dqsPasses();
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        assertEquals(List.of("s1", "s1"), encounters.patchedUuids, "the verdict, then Tanuh's answer");
        assertEquals("QC Pass", encounters.screenings.get("s1").getObservation("QC status"));
        verify(model).submit(any(), anyList(), any());
        verify(errorRecords).delete(record);
    }

    @Test
    public void aFailedRetryKeepsTheRecordWithAFreshLogAndReportsFailure() throws Exception {
        screening("s1", "No");
        dqsPasses();
        doThrow(new HighRiskModelException("model down")).when(model).submit(any(), anyList(), any());
        waitingAre(waiting("s1", ErrorTypeFollowUpStep.Process));

        assertFalse(retryWorker.processWaiting());

        verify(errors).errorOccurred("s1", TanuhErrorService.MODEL_CALL_FAILED, "HighRiskModelException: model down");
        verify(errorRecords, never()).delete(any(ErrorRecord.class));
        assertEquals(List.of("s1"), encounters.patchedUuids, "the verdict stands; only the hand-over waits");
    }

    // The verdict is on the screening and only the hand-over failed, so the retry hands it over without a second check.
    @Test
    public void aWrittenScreeningWhoseHandOverFailedIsHandedOverAgainWithoutASecondCheck() throws Exception {
        GeneralEncounter s = screening("s1", "No");
        s.addObservation("QC status", "QC Pass");
        encounters.touch(s, JOB_USER);
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(model).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
        verifyNoInteractions(dqs);
        assertEquals(List.of("s1"), encounters.patchedUuids, "only Tanuh's answer is written, not a second verdict");
        assertEquals(List.of(ProcessScreeningTest.callMade("Yes")), encounters.patchBodies);
        verify(errorRecords).delete(record);
    }

    // A failed send opened the record, then a retry could not read the screening, so the record's newest reason is no
    // longer the model call. The screening still waits to be sent: the main job skipped it while the record was open,
    // and its read position has moved past, so this retry is the only way it is ever sent.
    @Test
    public void aWaitingHandOverWhoseRecordLastFailedOnAReadIsStillSent() throws Exception {
        GeneralEncounter s = screening("s1", "No");
        s.addObservation("QC status", "QC Pass");
        encounters.touch(s, JOB_USER);
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.SCREENING_PROCESSING_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(model).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
        assertEquals(List.of(ProcessScreeningTest.callMade("Yes")), encounters.patchBodies);
        verify(errorRecords).delete(record);
    }

    // The same record on a screening that is no longer waiting, such as one marked QC Fail and No by a verdict write
    // whose reply was lost: it is settled without a send.
    @Test
    public void aRecordOnAScreeningNoLongerWaitingIsSettledWithoutASend() throws Exception {
        GeneralEncounter s = screening("s1", "No");
        s.addObservation("QC status", "QC Fail");
        s.addObservation("OCSHR Call Made", "No");
        encounters.touch(s, JOB_USER);
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.SCREENING_PROCESSING_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verifyNoInteractions(model);
        assertTrue(encounters.patchBodies.isEmpty());
        verify(errorRecords).delete(record);
    }

    @Test
    public void aHandOverThatStillFailsKeepsWaiting() throws Exception {
        GeneralEncounter s = screening("s1", "No");
        s.addObservation("QC status", "QC Pass");
        encounters.touch(s, JOB_USER);
        doThrow(new HighRiskModelException("model down")).when(model).submit(any(), anyList(), any());
        waitingAre(waiting("s1", ErrorTypeFollowUpStep.Process));

        assertFalse(retryWorker.processWaiting());

        verify(errors).errorOccurred("s1", TanuhErrorService.MODEL_CALL_FAILED, "HighRiskModelException: model down");
        verify(errorRecords, never()).delete(any(ErrorRecord.class));
        verifyNoInteractions(dqs);
    }

    @Test
    public void aWrittenScreeningNoLongerMarkedPassIsNotHandedOver() {
        GeneralEncounter s = screening("s1", "No");
        s.addObservation("QC status", "QC Fail");
        encounters.touch(s, JOB_USER);
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verifyNoInteractions(dqs, model);
        verify(errorRecords).delete(record);
    }

    // The record holds only the screening's id, so the retry sends the screening as it is now: a worker's edit
    // made while it waited is what gets checked.
    @Test
    public void theRetrySendsTheScreeningAsItIsNow() {
        screening("s1", "No");
        encounters.screenings.get("s1").addObservation("Any Symptoms", "Yes");
        encounters.workerEdits("s1");
        dqsPasses();
        waitingAre(waiting("s1", ErrorTypeFollowUpStep.Process));

        assertTrue(retryWorker.processWaiting());

        ArgumentCaptor<Supplier<Map<String, Object>>> record = ArgumentCaptor.forClass(Supplier.class);
        verify(dqs).submit(eq(DqsClient.ORAL_SCREENING), record.capture());
        assertEquals(true, record.getValue().get().get("any_symptoms"));
    }

    @Test
    public void aDataQualityFailureKeepsTheScreeningWaiting() {
        screening("s1", "No");
        when(dqs.submit(eq(DqsClient.ORAL_SCREENING), any(Supplier.class))).thenThrow(new DqsException("DQS at dqs did not answer"));
        waitingAre(waiting("s1", ErrorTypeFollowUpStep.Process));

        assertFalse(retryWorker.processWaiting());

        verify(errors).errorOccurred("s1", TanuhErrorService.DATA_QUALITY_CALL_FAILED, "DqsException: DQS at dqs did not answer");
        verify(errorRecords, never()).delete(any(ErrorRecord.class));
    }

    @Test
    public void aScreeningChangedDuringItsRetryKeepsWaitingWithoutFailing() {
        screening("s1", "No");
        when(dqs.submit(eq(DqsClient.ORAL_SCREENING), any(Supplier.class))).thenAnswer(invocation -> {
            encounters.workerEdits("s1");
            return ProcessScreeningTest.passed();
        });
        waitingAre(waiting("s1", ErrorTypeFollowUpStep.Process));

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords, never()).delete(any(ErrorRecord.class));
        assertTrue(encounters.patchedUuids.isEmpty());
    }

    @Test
    public void aPatientDeletedWhileTheScreeningWaitedStopsItWaiting() {
        screening("s1", "No");
        when(subjects.getSubjectOrThrow(anyString())).thenReturn(patient(true));
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords).delete(record);
        verifyNoInteractions(dqs, model);
    }

    @Test
    public void aRecordWhoseLastErrorIsTerminalIsLeftAlone() {
        screening("s1", "No");
        waitingAre(waiting("s1", ErrorTypeFollowUpStep.Terminal));

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords, never()).delete(any(ErrorRecord.class));
        verifyNoInteractions(dqs, model);
    }

    @Test
    public void oneFailedRetryReportsFailureAndTheOthersAreStillTried() throws Exception {
        screening("s1", "No");
        screening("s2", "No");
        dqsPasses();
        doAnswer(invocation -> {
            if ("s1".equals(invocation.getArgument(0))) throw new HighRiskModelException("model down");
            return new Submission(Submission.Outcome.ACCEPTED, "{}");
        }).when(model).submit(anyString(), anyList(), any());
        ErrorRecord first = waiting("s1", ErrorTypeFollowUpStep.Process);
        ErrorRecord second = waiting("s2", ErrorTypeFollowUpStep.Process);
        waitingAre(first, second);

        assertFalse(retryWorker.processWaiting());

        verify(errorRecords, never()).delete(first);
        verify(errorRecords).delete(second);
    }

    @Test
    public void aScreeningThatCannotBeReadKeepsWaitingAndReportsFailure() {
        waitingAre(waiting("s1", ErrorTypeFollowUpStep.Process));
        encounters.failReadsWith = HttpServerErrorException.create(HttpStatus.BAD_GATEWAY, "Bad Gateway", HttpHeaders.EMPTY, null, null);

        assertFalse(retryWorker.processWaiting());

        verify(errors).errorOccurred(eq("s1"), eq(TanuhErrorService.SCREENING_PROCESSING_FAILED), startsWith("BadGateway"));
        verify(errorRecords, never()).delete(any(ErrorRecord.class));
    }

    private static HttpClientErrorException notFound() {
        return HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", HttpHeaders.EMPTY, null, null);
    }

    // Review finding: sign-in happens on a run's first call, and a 404 there (a wrong address, a proxy) read as
    // "screening gone", so every waiting record was dropped behind a green check.
    @Test
    public void aWrongAddressOrFailedSignInFailsTheRunBeforeAnyRecordIsTouched() {
        screening("s1", "No");
        waitingAre(waiting("s1", ErrorTypeFollowUpStep.Process), waiting("gone", ErrorTypeFollowUpStep.Process));
        encounters.failListsWith = notFound();
        encounters.failReadsWith = notFound();

        assertThrows(HttpClientErrorException.NotFound.class, () -> retryWorker.processWaiting());

        verify(errorRecords, never()).delete(any(ErrorRecord.class));
        verifyNoInteractions(errors, dqs, model);
    }

    @Test
    public void processErrorAlsoFailsBeforeTouchingTheRecordWhenTheAddressOrSignInFails() {
        when(errorRecords.findByAvniEntityTypeAndEntityId(AvniEntityType.GeneralEncounter, "s1")).thenReturn(waiting("s1", ErrorTypeFollowUpStep.Process));
        encounters.failListsWith = notFound();
        encounters.failReadsWith = notFound();

        assertThrows(HttpClientErrorException.NotFound.class, () -> retryWorker.processError("s1"));

        verify(errorRecords, never()).delete(any(ErrorRecord.class));
    }

    // A run with nothing waiting makes no call to Avni, as before.
    @Test
    public void nothingWaitingMakesNoAvniCall() {
        waitingAre();

        assertTrue(retryWorker.processWaiting());

        assertEquals(0, encounters.listCalls);
    }

    @Test
    public void processErrorRetriesThatScreeningAndFailsLoudlyWhileItStillWaits() throws Exception {
        screening("s1", "No");
        dqsPasses();
        doThrow(new HighRiskModelException("model down")).when(model).submit(any(), anyList(), any());
        when(errorRecords.findByAvniEntityTypeAndEntityId(AvniEntityType.GeneralEncounter, "s1")).thenReturn(waiting("s1", ErrorTypeFollowUpStep.Process));

        assertThrows(IllegalStateException.class, () -> retryWorker.processError("s1"));

        verify(errorRecords, never()).delete(any(ErrorRecord.class));
    }

    @Test
    public void processErrorSettlesThatScreeningWhenItsRetrySucceeds() throws Exception {
        screening("s1", "No");
        dqsPasses();
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process);
        when(errorRecords.findByAvniEntityTypeAndEntityId(AvniEntityType.GeneralEncounter, "s1")).thenReturn(record);

        retryWorker.processError("s1");

        verify(errorRecords).delete(record);
    }

    // Tanuh holds the case with other photos. The call was made, so the retry marks it Yes, reports it and settles its
    // record: nothing waits for a person in the integration's error records.
    @Test
    public void aHandOverRetryThatMeetsAConflictIsMarkedSentAndSettled() throws Exception {
        GeneralEncounter s = screening("s1", "No");
        s.addObservation("QC status", "QC Pass");
        encounters.touch(s, JOB_USER);
        when(model.submit(anyString(), anyList(), any())).thenReturn(new Submission(Submission.Outcome.CONFLICT, CONFLICT));
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords).delete(record);
        verifyNoInteractions(errors);
        verify(alerts).screeningNeedsAPerson(eq("s1"), eq(TanuhAlerts.Reason.HELD_WITH_OTHER_PHOTOS), contains("CASE_EXISTS_WITH_DIFFERENT_MANIFEST"));
        verifyNoInteractions(dqs);
        assertEquals("Yes", encounters.screenings.get("s1").getObservation("OCSHR Call Made"));
    }

    // The same conflict met by a retry that checks the screening in full.
    @Test
    public void aCheckedRetryThatMeetsAConflictIsMarkedSentAndSettled() throws Exception {
        screening("s1", "No");
        dqsPasses();
        when(model.submit(anyString(), anyList(), any())).thenReturn(new Submission(Submission.Outcome.CONFLICT, CONFLICT));
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords).delete(record);
        verifyNoInteractions(errors);
        verify(alerts).screeningNeedsAPerson(eq("s1"), eq(TanuhAlerts.Reason.HELD_WITH_OTHER_PHOTOS), contains("CASE_EXISTS_WITH_DIFFERENT_MANIFEST"));
        assertEquals(List.of("s1", "s1"), encounters.patchedUuids, "the verdict, then OCSHR Call Made");
        assertEquals("Yes", encounters.screenings.get("s1").getObservation("OCSHR Call Made"));
    }

    // A breast cancer screening has no hand-over: it is checked again, its verdict written, and it stops waiting.
    @Test
    public void aWaitingBreastCancerScreeningIsCheckedAndStopsWaiting() {
        encounters.add("b1", BreastCancerScreeningWorkerTest.BREAST_CANCER_SCREENING_TYPE, Map.of("PS Height cm", 155));
        when(dqs.submit(eq(DqsClient.BREAST_CANCER_SCREENING), anyMap())).thenReturn(BreastCancerScreeningWorkerTest.passed());
        ErrorRecord record = waiting("b1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        assertEquals(List.of(ProcessScreeningTest.verdict("QC Pass")), encounters.patchBodies);
        verify(errorRecords).delete(record);
        verifyNoInteractions(model);
    }

    // The job wrote its verdict before the record was settled, as when the delete itself failed.
    @Test
    public void aBreastCancerScreeningTheJobWroteLastStopsWaitingWithoutASecondCheck() {
        GeneralEncounter s = encounters.add("b1", BreastCancerScreeningWorkerTest.BREAST_CANCER_SCREENING_TYPE, Map.of("QC status", "QC Pass"));
        encounters.touch(s, JOB_USER);
        ErrorRecord record = waiting("b1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords).delete(record);
        verify(dqs, never()).submit(eq(DqsClient.BREAST_CANCER_SCREENING), anyMap());
        assertTrue(encounters.patchBodies.isEmpty());
    }

    @Test
    public void aBreastCancerScreeningTheServiceStillCannotTakeKeepsWaiting() {
        encounters.add("b1", BreastCancerScreeningWorkerTest.BREAST_CANCER_SCREENING_TYPE, Map.of());
        when(dqs.submit(eq(DqsClient.BREAST_CANCER_SCREENING), anyMap())).thenThrow(new DqsException("DQS cannot take breast_cancer_screening b1 right now (503): busy"));
        ErrorRecord record = waiting("b1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertFalse(retryWorker.processWaiting());

        verify(errorRecords, never()).delete(any());
        verify(errors).errorOccurred(eq("b1"), eq(TanuhErrorService.DATA_QUALITY_CALL_FAILED), anyString());
    }

    // The main job's read position has moved past it, so dropping its record would leave it unchecked for good.
    @Test
    public void aWaitingBreastCancerScreeningKeepsWaitingWhileTheCheckIsOff() {
        IntegrationSystemConfig user = new IntegrationSystemConfig();
        user.setKey("avni_user");
        user.setValue(JOB_USER);
        IntegrationSystemConfig off = new IntegrationSystemConfig();
        off.setKey("dqs_enabled");
        off.setValue("false");
        IntegrationSystem system = new IntegrationSystem();
        system.setId(15);
        ReflectionTestUtils.setField(system, "name", "tanuh_uat_local");
        context.set(new TanuhConfig(new IntegrationSystemConfigCollection(List.of(user, off)), system));
        encounters.add("b1", BreastCancerScreeningWorkerTest.BREAST_CANCER_SCREENING_TYPE, Map.of());
        ErrorRecord record = waiting("b1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords, never()).delete(any());
        verify(dqs, never()).submit(eq(DqsClient.BREAST_CANCER_SCREENING), anyMap());
    }

    // The breast cancer screening rows were dropped while it waited: retried as an Oral Screening it would be skipped and dropped.
    @Test
    public void aScreeningOfATypeNoRowNamesKeepsWaitingAndFailsTheRetry() {
        context.setConcepts(TanuhConceptsFixture.editedBy(rows -> {
            rows.removeIf(row -> TanuhConcepts.BREAST_CANCER_SCREENING_CONCEPTS.stream().anyMatch(concept -> concept.key().equals(row.key())));
            return rows;
        }));
        encounters.add("b1", BreastCancerScreeningWorkerTest.BREAST_CANCER_SCREENING_TYPE, Map.of());
        ErrorRecord record = waiting("b1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertFalse(retryWorker.processWaiting());

        verify(errorRecords, never()).delete(any());
        verifyNoInteractions(dqs, model);
    }

    // A diabetes screening, of either form, is retried as a breast cancer screening is: checked again, its verdict written,
    // and it stops waiting.
    @Test
    public void aWaitingDiabetesScreeningIsCheckedAndStopsWaiting() {
        encounters.add("d1", DiabetesScreeningWorkerTest.DIABETES_SCREENING_TYPE, Map.of("Blood Glucose capture method", "Device run",
                "Blood Glucose value from device", 145));
        encounters.add("t1", DiabetesScreeningWorkerTest.TYPE_1_DIABETES_SCREENING_TYPE, Map.of());
        when(dqs.submit(eq(DqsClient.DIABETES_SCREENING), anyMap())).thenReturn(DiabetesScreeningWorkerTest.passed());
        ErrorRecord diabetes = waiting("d1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        ErrorRecord type1 = waiting("t1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(diabetes, type1);

        assertTrue(retryWorker.processWaiting());

        assertEquals(List.of("d1", "t1"), encounters.patchedUuids);
        assertEquals(List.of(ProcessScreeningTest.verdict("QC Pass"), ProcessScreeningTest.verdict("QC Pass")), encounters.patchBodies);
        verify(errorRecords).delete(diabetes);
        verify(errorRecords).delete(type1);
        verify(dqs, never()).submit(eq(DqsClient.ORAL_SCREENING), anyMap());
        verify(dqs, never()).submit(eq(DqsClient.BREAST_CANCER_SCREENING), anyMap());
        verifyNoInteractions(model);
    }

    @Test
    public void aDiabetesScreeningTheJobWroteLastStopsWaitingWithoutASecondCheck() {
        GeneralEncounter s = encounters.add("d1", DiabetesScreeningWorkerTest.DIABETES_SCREENING_TYPE, Map.of("QC status", "QC Pass"));
        encounters.touch(s, JOB_USER);
        ErrorRecord record = waiting("d1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords).delete(record);
        verify(dqs, never()).submit(eq(DqsClient.DIABETES_SCREENING), anyMap());
        assertTrue(encounters.patchBodies.isEmpty());
    }

    @Test
    public void aDiabetesScreeningTheServiceStillCannotTakeKeepsWaiting() {
        encounters.add("t1", DiabetesScreeningWorkerTest.TYPE_1_DIABETES_SCREENING_TYPE, Map.of());
        when(dqs.submit(eq(DqsClient.DIABETES_SCREENING), anyMap())).thenThrow(new DqsException("DQS has no route for diabetes_screening t1 (404)"));
        ErrorRecord record = waiting("t1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertFalse(retryWorker.processWaiting());

        verify(errorRecords, never()).delete(any());
        verify(errors).errorOccurred(eq("t1"), eq(TanuhErrorService.DATA_QUALITY_CALL_FAILED), anyString());
    }

    @Test
    public void aWaitingDiabetesScreeningKeepsWaitingWhileTheCheckIsOff() {
        IntegrationSystemConfig user = new IntegrationSystemConfig();
        user.setKey("avni_user");
        user.setValue(JOB_USER);
        IntegrationSystemConfig off = new IntegrationSystemConfig();
        off.setKey("dqs_enabled");
        off.setValue("false");
        IntegrationSystem system = new IntegrationSystem();
        system.setId(15);
        ReflectionTestUtils.setField(system, "name", "tanuh_uat_local");
        context.set(new TanuhConfig(new IntegrationSystemConfigCollection(List.of(user, off)), system));
        encounters.add("d1", DiabetesScreeningWorkerTest.DIABETES_SCREENING_TYPE, Map.of());
        ErrorRecord record = waiting("d1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(errorRecords, never()).delete(any());
        verify(dqs, never()).submit(eq(DqsClient.DIABETES_SCREENING), anyMap());
    }

    // The diabetes rows were dropped while it waited: it keeps waiting, as a breast cancer screening does.
    @Test
    public void aDiabetesScreeningWithoutTheDiabetesRowsKeepsWaitingAndFailsTheRetry() {
        context.setConcepts(TanuhConceptsFixture.editedBy(rows -> {
            rows.removeIf(row -> TanuhConcepts.DIABETES_SCREENING_CONCEPTS.stream().anyMatch(concept -> concept.key().equals(row.key())));
            return rows;
        }));
        encounters.add("d1", DiabetesScreeningWorkerTest.DIABETES_SCREENING_TYPE, Map.of());
        ErrorRecord record = waiting("d1", ErrorTypeFollowUpStep.Process, TanuhErrorService.DATA_QUALITY_CALL_FAILED);
        waitingAre(record);

        assertFalse(retryWorker.processWaiting());

        verify(errorRecords, never()).delete(any());
        verifyNoInteractions(dqs, model);
    }

    // The send timed out although Tanuh stored the case and wrote its result. The screening, last changed by Tanuh's
    // service, is handed over again without a second check; Tanuh answers the identical resend with its 200.
    @Test
    public void aTimedOutSendThatTanuhScoredIsMarkedSent() throws Exception {
        GeneralEncounter s = screening("s1", "No");
        s.addObservation("QC status", "QC Pass");
        encounters.touch(s, ProcessScreeningTest.HIGH_RISK_USER);
        ErrorRecord record = waiting("s1", ErrorTypeFollowUpStep.Process);
        waitingAre(record);

        assertTrue(retryWorker.processWaiting());

        verify(model).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
        assertEquals(List.of(ProcessScreeningTest.callMade("Yes")), encounters.patchBodies);
        verify(errorRecords).delete(record);
        verifyNoInteractions(dqs);
    }
}
