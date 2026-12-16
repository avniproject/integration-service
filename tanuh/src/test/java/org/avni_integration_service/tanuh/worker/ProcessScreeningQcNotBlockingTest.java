package org.avni_integration_service.tanuh.worker;

import org.avni_integration_service.avni.domain.GeneralEncounter;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.avni.repository.AvniSubjectRepository;
import org.avni_integration_service.integration_data.domain.AvniEntityType;
import org.avni_integration_service.integration_data.domain.error.ErrorRecord;
import org.avni_integration_service.integration_data.domain.IntegrationSystem;
import org.avni_integration_service.integration_data.domain.config.IntegrationSystemConfig;
import org.avni_integration_service.integration_data.domain.config.IntegrationSystemConfigCollection;
import org.avni_integration_service.integration_data.repository.ErrorRecordRepository;
import org.avni_integration_service.integration_data.repository.IntegratingEntityStatusRepository;
import org.avni_integration_service.tanuh.config.TanuhConfig;
import org.avni_integration_service.tanuh.config.TanuhContextProvider;
import org.avni_integration_service.tanuh.domain.TanuhConcepts.Concept;
import org.avni_integration_service.tanuh.domain.TanuhConceptsFixture;
import org.avni_integration_service.tanuh.dqs.DqsClient;
import org.avni_integration_service.tanuh.dqs.DqsException;
import org.avni_integration_service.tanuh.dqs.DqsResult;
import org.avni_integration_service.tanuh.model.HighRiskModelClient;
import org.avni_integration_service.tanuh.model.HighRiskModelException;
import org.avni_integration_service.tanuh.model.Submission;
import org.avni_integration_service.tanuh.service.PhotoOutsideStorageException;
import org.avni_integration_service.tanuh.service.SentScreenings;
import org.avni_integration_service.tanuh.service.TanuhAlerts;
import org.avni_integration_service.tanuh.service.TanuhErrorService;
import org.avni_integration_service.tanuh.service.TanuhPhotoDownloader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

import static org.avni_integration_service.tanuh.worker.ProcessScreeningTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

// Tanuh made the data quality check information only (Fathima for Tanuh, 15 Dec 2026, PE-375): without a
// qc_blocks_model row saying true, a screening that fails QC keeps its QC Fail and is still handed to Tanuh's model.
// The photo guards hold whatever the setting. ProcessScreeningTest pins the blocking mode.
@ExtendWith(MockitoExtension.class)
public class ProcessScreeningQcNotBlockingTest {
    private static final String S3_PHOTO = "https://s3.ap-south-1.amazonaws.com/prod-user-media/tanuh_uat/s1-0.jpg";
    private static final String BARE = "0f3c2b1a-9d8e-4c7b-a6f5-e4d3c2b1a090.jpg";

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
    private OralScreeningWorker worker;

    @BeforeEach
    public void setUp() throws Exception {
        configure();
        context.setConcepts(TanuhConceptsFixture.defaults());
        encounters = new FakeAvniEncounterRepository(JOB_USER, Date.from(Instant.parse("2026-10-07T00:00:00Z")));
        worker = new OralScreeningWorker(encounters, subjects, dqs, downloader, model, errors, alerts, sent, errorRecords, statuses, context, CLOCK, 10);
        Subject live = new Subject();
        live.setVoided(false);
        lenient().when(subjects.getSubjectOrThrow(anyString())).thenReturn(live);
        // The patient's registration goes ahead of every screening; the service stores it and the tests leave it be.
        lenient().when(dqs.submit(eq(DqsClient.REGISTRATION), anyMap())).thenReturn(passed());
        lenient().when(downloader.sign(anyString())).thenAnswer(invocation -> invocation.getArgument(0) + "?X-Amz-Signature=signed");
        // Tanuh's model service takes every screening unless a test says otherwise.
        lenient().when(model.submit(anyString(), anyList(), any())).thenReturn(new Submission(Submission.Outcome.ACCEPTED, "{}"));
    }

    @AfterEach
    public void tearDown() {
        TanuhContextProvider.clear();
    }

    // The job user and Tanuh's user, without a qc_blocks_model row, and any other rows given.
    private void configure(IntegrationSystemConfig... more) {
        List<IntegrationSystemConfig> rows = new ArrayList<>(List.of(config("avni_user", JOB_USER), config("high_risk_avni_user", HIGH_RISK_USER)));
        rows.addAll(List.of(more));
        IntegrationSystem system = new IntegrationSystem();
        system.setId(15);
        ReflectionTestUtils.setField(system, "name", "tanuh_uat_local");
        context.set(new TanuhConfig(new IntegrationSystemConfigCollection(rows), system));
    }

    private static IntegrationSystemConfig config(String key, String value) {
        IntegrationSystemConfig row = new IntegrationSystemConfig();
        row.setKey(key);
        row.setValue(value);
        return row;
    }

    private void dqsIsDown() {
        when(dqs.submit(eq(DqsClient.ORAL_SCREENING), any(Supplier.class))).thenThrow(new DqsException("DQS at dqs did not answer"));
    }

    // Sent first, and the outage recorded only after the send, so a retry running beside this run cannot send it too.
    private void sentThenLeftWaitingForTheCheck() throws Exception {
        verify(model).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
        InOrder order = inOrder(model, errors);
        order.verify(model).submit(anyString(), anyList(), any());
        order.verify(errors).errorOccurred("s1", TanuhErrorService.DATA_QUALITY_CALL_FAILED, "DqsException: DQS at dqs did not answer");
    }

    private GeneralEncounter screeningWithAPhoto(String uuid) {
        return encounters.add(uuid, Map.of(PHOTOS, List.of(row(S3_PHOTO, "No"))));
    }

    private void dqsSays(DqsResult result) {
        when(dqs.submit(eq(DqsClient.ORAL_SCREENING), any(Supplier.class))).thenReturn(result);
    }

    private Optional<Concept> recordedAnswer(String uuid) {
        return sent.find(uuid).flatMap(SentScreenings.SentScreening::callMade);
    }

    @Test
    public void aScreeningThatFailsQcIsHandedOverAndKeepsItsQcFail() throws Exception {
        GeneralEncounter s = screeningWithAPhoto("s1");
        dqsSays(failedRule());

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        assertEquals(List.of(verdict("QC Fail"), callMade("Yes")), encounters.patchBodies);
        verify(model).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
        assertEquals(Optional.of(Concept.YES), recordedAnswer("s1"));
        verifyNoInteractions(errors);
    }

    @Test
    public void aScreeningThatPassesQcIsHandedOverAsBefore() throws Exception {
        GeneralEncounter s = screeningWithAPhoto("s1");
        dqsSays(passed());

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        assertEquals(List.of(verdict("QC Pass"), callMade("Yes")), encounters.patchBodies);
        verify(model).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
    }

    // Tanuh's model has nothing to look at, so the photos hold it back, not the verdict.
    @Test
    public void aFailedQcScreeningWithoutPhotosIsMarkedNotSent() {
        GeneralEncounter s = encounters.add("s1", Map.of("Able to Open Mouth?", "No"));
        dqsSays(failedRule());

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        assertEquals(List.of(failVerdict()), encounters.patchBodies);
        verifyNoInteractions(model);
        assertEquals(Optional.of(Concept.NO), recordedAnswer("s1"));
    }

    // A photo Avni will not sign is outside the organisation's media storage: it holds the screening back whatever the setting.
    @Test
    public void aPhotoAvniRefusesStillFailsQcAndIsMarkedNotSent() throws Exception {
        GeneralEncounter s = encounters.add("s1", Map.of(PHOTOS, List.of(row(S3_PHOTO, "No"),
                row("https://s3.ap-south-1.amazonaws.com/prod-user-media/tanuh_uat/s1-1.jpg", "No"))));
        when(dqs.submit(eq(DqsClient.ORAL_SCREENING), any(Supplier.class))).thenAnswer(invocation -> {
            ((Supplier<?>) invocation.getArgument(1)).get();
            return passed();
        });
        when(downloader.sign(contains("s1-1"))).thenThrow(new PhotoOutsideStorageException("outside", null));

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        assertEquals(List.of(failVerdict()), encounters.patchBodies);
        verify(alerts).screeningNeedsAPerson(eq("s1"), eq(TanuhAlerts.Reason.PHOTO_OUTSIDE_STORAGE), anyString());
        verifyNoInteractions(model);
    }

    // The job's QC Fail for a photo not yet uploaded is not a decision on the hand-over: the next time the version is
    // seen it is left alone, with OCSHR Call Made still empty for the edit that brings the photo.
    @Test
    public void aPhotoNotUploadedStillWaitsAndIsNeverMarkedNotSent() throws Exception {
        GeneralEncounter s = encounters.add("s1", Map.of(PHOTOS, List.of(row(BARE, "No"))));
        worker.processScreening(s, true);

        assertEquals(ScreeningOutcome.SKIPPED, worker.processScreening(encounters.screenings.get("s1"), true));

        assertEquals(List.of(verdict("QC Fail")), encounters.patchBodies);
        assertTrue(sent.find("s1").isEmpty());
        verifyNoInteractions(model);
    }

    // Built by hand rather than by a first run: with the fixed clock that run's verdict would match the second one, the
    // second PATCH would change nothing, and the job would no longer be the last editor when it writes OCSHR Call Made.
    @Test
    public void theEditThatBringsTheUploadedPhotoIsSentEvenWhenItFailsQc() throws Exception {
        GeneralEncounter s = encounters.add("s1", Map.of(PHOTOS, List.of(row(BARE, "No")),
                "QC status", "QC Fail", "QC check time", "2026-10-06T09:15:00.000Z"));
        encounters.touch(s, JOB_USER);

        s.addObservation(PHOTOS, List.of(row(S3_PHOTO, "No")));
        encounters.workerEdits("s1");
        dqsSays(failedRule());

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(encounters.getGeneralEncounter("s1"), true));

        assertEquals(List.of(verdict("QC Fail"), callMade("Yes")), encounters.patchBodies);
        verify(model, times(1)).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
    }

    // The job stopped between Tanuh's acceptance and the Call Made write. Its verdict stands, so it is not checked again.
    @Test
    public void aFailedQcHandOverCutShortIsFinishedOnTheNextListing() throws Exception {
        GeneralEncounter s = screeningWithAPhoto("s1");
        s.addObservation("QC status", "QC Fail");
        s.addObservation("QC check time", CHECK_TIME);
        encounters.touch(s, JOB_USER);

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        verify(model).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
        verifyNoInteractions(dqs);
        assertEquals(List.of(callMade("Yes")), encounters.patchBodies);
    }

    @Test
    public void aFailedQcScreeningWhoseSendFailsIsHandedOverAgain() throws Exception {
        GeneralEncounter s = screeningWithAPhoto("s1");
        dqsSays(failedRule());
        when(model.submit(anyString(), anyList(), any()))
                .thenThrow(new HighRiskModelException("Model service answered 500 for case s1: busy"))
                .thenReturn(new Submission(Submission.Outcome.ACCEPTED, "{}"));

        assertEquals(ScreeningOutcome.FAILED, worker.processScreening(s, true));
        verify(errors).errorOccurred(eq("s1"), eq(TanuhErrorService.MODEL_CALL_FAILED), anyString());

        assertEquals(ScreeningOutcome.WRITTEN, worker.handOverAgain(encounters.screenings.get("s1")));

        assertEquals(callMade("Yes"), encounters.patchBodies.get(encounters.patchBodies.size() - 1));
        verify(model, times(2)).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
    }

    // A No is final, whatever the setting.
    @Test
    public void aFailedQcScreeningMarkedNotSentStaysNotSent() {
        GeneralEncounter s = encounters.add("s1", Map.of(PHOTOS, List.of(row(S3_PHOTO, "No")), "OCSHR Call Made", "No"));
        sent.answer("s1", Concept.NO);
        dqsSays(failedRule());

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        verifyNoInteractions(model);
        assertEquals(List.of(verdict("QC Fail")), encounters.patchBodies);
    }

    // A screening goes to Tanuh's model once at most: an edit that fails QC after the send changes nothing there.
    @Test
    public void aSentScreeningThatFailsQcAfterAnEditIsNotSentAgain() {
        GeneralEncounter s = encounters.add("s1", Map.of(PHOTOS, List.of(row(S3_PHOTO, "No")), "OCSHR Call Made", "Yes"));
        sent.attempt("s1", List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg"));
        sent.answer("s1", Concept.YES);
        dqsSays(failedRule());

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        verifyNoInteractions(model);
        assertEquals(List.of(verdict("QC Fail")), encounters.patchBodies);
        assertEquals(Optional.of(Concept.YES), recordedAnswer("s1"));
    }

    // With the check off, a QC Fail from an earlier check does not hold back a hand-over that was cut short.
    @Test
    public void withTheCheckOffAJobWrittenQcFailIsHandedOver() throws Exception {
        configure(config("dqs_enabled", "false"));
        GeneralEncounter s = screeningWithAPhoto("s1");
        s.addObservation("QC status", "QC Fail");
        s.addObservation("QC check time", CHECK_TIME);
        encounters.touch(s, JOB_USER);

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        verifyNoInteractions(dqs);
        assertEquals(List.of(callMade("Yes")), encounters.patchBodies);
        verify(model).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
    }

    // While a QC Fail does not hold a screening back, neither does the data quality service being down: the screening
    // is sent with no verdict, and waits in the error queue for the retry to check it.
    @Test
    public void aDataQualityOutageStillSendsTheScreeningAndKeepsTheCheckWaiting() throws Exception {
        GeneralEncounter s = screeningWithAPhoto("s1");
        dqsIsDown();

        assertEquals(ScreeningOutcome.FAILED, worker.processScreening(s, true));

        assertEquals(List.of(callMade("Yes")), encounters.patchBodies);
        sentThenLeftWaitingForTheCheck();
    }

    // A phone's edit can carry the verdict of the version before. Left on, the screening would look checked.
    @Test
    public void anOutageOnAnEditCarryingAnOldVerdictRemovesIt() throws Exception {
        GeneralEncounter s = encounters.add("s1", Map.of(PHOTOS, List.of(row(S3_PHOTO, "No")),
                "QC status", "QC Fail", "QC check time", "2026-10-06T09:15:00.000Z"));
        encounters.touch(s, JOB_USER);
        encounters.workerEdits("s1");
        dqsIsDown();

        assertEquals(ScreeningOutcome.FAILED, worker.processScreening(encounters.getGeneralEncounter("s1"), true));

        Map<String, Object> verdictRemoved = new HashMap<>();
        verdictRemoved.put("QC status", null);
        verdictRemoved.put("QC check time", null);
        assertEquals(List.of(verdictRemoved, callMade("Yes")), encounters.patchBodies);
        assertNull(encounters.screenings.get("s1").getObservation("QC status"));
        sentThenLeftWaitingForTheCheck();
    }

    // A process that dies between removing the old verdict and recording the send leaves the screening with the job as
    // its last editor, no verdict, OCSHR Call Made empty and nothing recorded. It is checked and sent like a new one.
    private GeneralEncounter leftByTheJobWithNoVerdictAndNoSend() {
        GeneralEncounter s = screeningWithAPhoto("s1");
        encounters.touch(s, JOB_USER);
        return s;
    }

    @Test
    public void aScreeningTheJobLeftWithNoVerdictAndNoSendIsCheckedAndSent() throws Exception {
        GeneralEncounter s = leftByTheJobWithNoVerdictAndNoSend();
        dqsSays(passed());

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        verify(dqs).submit(eq(DqsClient.ORAL_SCREENING), any(Supplier.class));
        assertEquals(List.of(verdict("QC Pass"), callMade("Yes")), encounters.patchBodies);
        verify(model, times(1)).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
    }

    @Test
    public void aScreeningTheJobLeftWithNoVerdictAndNoSendWaitsWhileItsRecordIsOpen() {
        GeneralEncounter s = leftByTheJobWithNoVerdictAndNoSend();
        when(errorRecords.findByAvniEntityTypeAndEntityId(AvniEntityType.GeneralEncounter, "s1")).thenReturn(new ErrorRecord());

        assertEquals(ScreeningOutcome.SKIPPED, worker.processScreening(s, true));

        verifyNoInteractions(dqs, model);
        assertTrue(encounters.patchBodies.isEmpty());
    }

    // A send whose answer was lost is repeated with its first photos, and the check still waits.
    @Test
    public void aScreeningTheJobLeftWithNoVerdictAndASendWithNoAnswerIsSentAgainWithoutACheck() throws Exception {
        GeneralEncounter s = leftByTheJobWithNoVerdictAndNoSend();
        sent.attempt("s1", List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg"));

        assertEquals(ScreeningOutcome.WRITTEN, worker.processScreening(s, true));

        verifyNoInteractions(dqs);
        verify(model, times(1)).submit(eq("s1"), eq(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), any());
        assertEquals(List.of(callMade("Yes")), encounters.patchBodies);
    }

    @Test
    public void aRegistrationOutageAlsoSendsTheScreening() throws Exception {
        GeneralEncounter s = screeningWithAPhoto("s1");
        when(dqs.submit(eq(DqsClient.REGISTRATION), anyMap())).thenThrow(new DqsException("DQS at dqs did not answer"));

        assertEquals(ScreeningOutcome.FAILED, worker.processScreening(s, true));

        assertEquals(List.of(callMade("Yes")), encounters.patchBodies);
        sentThenLeftWaitingForTheCheck();
    }

    @Test
    public void anOutageAndAFailedSendKeepTheScreeningWaitingForBoth() throws Exception {
        GeneralEncounter s = screeningWithAPhoto("s1");
        dqsIsDown();
        when(model.submit(anyString(), anyList(), any())).thenThrow(new HighRiskModelException("Model service at ocshr did not answer: Read timed out"));

        assertEquals(ScreeningOutcome.FAILED, worker.processScreening(s, true));

        assertTrue(encounters.patchBodies.isEmpty());
        verify(errors).errorOccurred(eq("s1"), eq(TanuhErrorService.DATA_QUALITY_CALL_FAILED), anyString());
        verify(errors).errorOccurred(eq("s1"), eq(TanuhErrorService.MODEL_CALL_FAILED), anyString());
        assertEquals(Optional.of(List.of("s3://prod-user-media/tanuh_uat/s1-0.jpg")), sent.find("s1").flatMap(SentScreenings.SentScreening::imageUris));
        assertEquals(Optional.empty(), recordedAnswer("s1"));
    }

    @Test
    public void anOutageOnAScreeningWithoutPhotosMarksItNotSentAndKeepsTheCheckWaiting() {
        GeneralEncounter s = encounters.add("s1", Map.of("Able to Open Mouth?", "No"));
        dqsIsDown();

        assertEquals(ScreeningOutcome.FAILED, worker.processScreening(s, true));

        assertEquals(List.of(callMade("No")), encounters.patchBodies);
        verifyNoInteractions(model);
        verify(errors).errorOccurred("s1", TanuhErrorService.DATA_QUALITY_CALL_FAILED, "DqsException: DQS at dqs did not answer");
    }
}
