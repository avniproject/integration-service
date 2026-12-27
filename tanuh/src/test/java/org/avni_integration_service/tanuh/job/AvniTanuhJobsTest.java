package org.avni_integration_service.tanuh.job;

import com.bugsnag.Bugsnag;
import org.avni_integration_service.avni.client.AvniHttpClient;
import org.avni_integration_service.integration_data.context.IntegrationContext;
import org.avni_integration_service.integration_data.domain.IntegrationSystem;
import org.avni_integration_service.integration_data.domain.config.IntegrationSystemConfigCollection;
import org.avni_integration_service.tanuh.config.TanuhAvniSessionFactory;
import org.avni_integration_service.tanuh.config.TanuhConfig;
import org.avni_integration_service.tanuh.config.TanuhConceptsLoader;
import org.avni_integration_service.tanuh.domain.TanuhConceptsFixture;
import org.junit.jupiter.api.BeforeEach;
import org.avni_integration_service.tanuh.config.TanuhContextProvider;
import org.avni_integration_service.tanuh.worker.BreastCancerScreeningWorker;
import org.avni_integration_service.tanuh.worker.DiabetesScreeningWorker;
import org.avni_integration_service.tanuh.worker.OralScreeningWorker;
import org.avni_integration_service.tanuh.worker.TanuhScreeningRetryWorker;
import org.avni_integration_service.util.HealthCheckService;
import org.apache.log4j.AppenderSkeleton;
import org.apache.log4j.Logger;
import org.apache.log4j.spi.LoggingEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.stubbing.Answer;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class AvniTanuhJobsTest {
    @Mock
    private Bugsnag bugsnag;
    @Mock
    private HealthCheckService healthCheckService;
    @Mock
    private TanuhAvniSessionFactory sessionFactory;
    @Mock
    private AvniHttpClient avniHttpClient;
    @Mock
    private OralScreeningWorker worker;
    @Mock
    private BreastCancerScreeningWorker breastCancerScreeningWorker;
    @Mock
    private DiabetesScreeningWorker diabetesScreeningWorker;
    @Mock
    private TanuhScreeningRetryWorker retryWorker;
    @Mock
    private TanuhConceptsLoader conceptsLoader;
    private final TanuhContextProvider contextProvider = new TanuhContextProvider();
    private static final Instant T = Instant.parse("2026-12-07T10:00:00Z");
    private final Clock[] now = {Clock.fixed(T, ZoneOffset.UTC)};
    private final Clock testClock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now[0].instant();
        }
    };
    private final TanuhRunFailures failures = new TanuhRunFailures(testClock);
    private final List<LoggingEvent> errors = new ArrayList<>();
    private final AppenderSkeleton errorCollector = new AppenderSkeleton() {
        @Override
        protected void append(LoggingEvent event) {
            if (event.getLevel().toInt() == org.apache.log4j.Level.ERROR_INT) errors.add(event);
        }

        @Override
        public void close() {
        }

        @Override
        public boolean requiresLayout() {
            return false;
        }
    };

    @BeforeEach
    public void loadNames() {
        Logger.getLogger(AvniTanuhMainJob.class).addAppender(errorCollector);
        Logger.getLogger(AvniTanuhErrorJob.class).addAppender(errorCollector);
        lenient().when(conceptsLoader.load(any())).thenReturn(TanuhConceptsFixture.defaults());
    }

    private TanuhConfig config(String name) {
        IntegrationSystem system = new IntegrationSystem();
        system.setId(7);
        ReflectionTestUtils.setField(system, "name", name);
        return new TanuhConfig(new IntegrationSystemConfigCollection(List.of()), system);
    }

    @AfterEach
    public void tearDown() {
        Logger.getLogger(AvniTanuhMainJob.class).removeAppender(errorCollector);
        Logger.getLogger(AvniTanuhErrorJob.class).removeAppender(errorCollector);
        TanuhContextProvider.clear();
        IntegrationContext.removeContext();
    }

    private List<String> recordContextsWhenPinged(String slug) {
        List<String> seen = new ArrayList<>();
        doAnswer(invocation -> {
            seen.add(contextProvider.get().getIntegrationSystem().getName());
            seen.add(IntegrationContext.get().getName());
            return null;
        }).when(healthCheckService).success(slug);
        return seen;
    }

    private void assertContextsCleared() {
        assertThrows(IllegalStateException.class, contextProvider::get);
        assertThrows(IllegalStateException.class, contextProvider::getConcepts);
        assertThrows(IllegalStateException.class, IntegrationContext::get);
    }

    @Test
    public void mainJobRunsInItsOrganisationsContextAndPingsItsOwnCheck() {
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, diabetesScreeningWorker, conceptsLoader, failures);
        List<String> seen = recordContextsWhenPinged("tanuh_uat_local");
        List<String> seenByWorker = new ArrayList<>();
        doAnswer(invocation -> {
            seenByWorker.add(IntegrationContext.get().getName());
            return null;
        }).when(worker).processNew();

        job.execute(config("Tanuh_UAT_Local"));

        assertEquals(List.of("Tanuh_UAT_Local", "Tanuh_UAT_Local"), seen);
        assertEquals(List.of("Tanuh_UAT_Local"), seenByWorker);
        verify(avniHttpClient).setAvniSession(any());
        verify(healthCheckService, never()).failure(anyString());
        assertContextsCleared();
    }

    @Test
    public void mainJobChecksBreastCancerScreeningsAfterOralOnes() {
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, diabetesScreeningWorker, conceptsLoader, failures);

        job.execute(config("Tanuh_UAT_Local"));

        InOrder order = inOrder(worker, breastCancerScreeningWorker, healthCheckService);
        order.verify(worker).processNew();
        order.verify(breastCancerScreeningWorker).processNew();
        order.verify(healthCheckService).success("tanuh_uat_local");
    }

    // The two passes share nothing, so the breast cancer screenings are still checked when the oral pass fails; the run fails.
    @Test
    public void aFailedOralPassStillChecksBreastCancerScreeningsAndFailsTheRun() {
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, diabetesScreeningWorker, conceptsLoader, failures);
        IllegalStateException oralFailure = new IllegalStateException("No TanuhOralScreening cursor row for this organisation. Run its setup script.");
        IllegalStateException breastCancerScreeningFailure = new IllegalStateException("No TanuhBreastCancerScreening cursor row for this organisation. Run its setup script.");
        doThrow(oralFailure).when(worker).processNew();
        doThrow(breastCancerScreeningFailure).when(breastCancerScreeningWorker).processNew();

        job.execute(config("Tanuh_UAT_Local"));

        verify(breastCancerScreeningWorker).processNew();
        verify(healthCheckService).failure("tanuh_uat_local");
        verify(healthCheckService, never()).success(anyString());
        verify(bugsnag).notify(oralFailure);
        assertEquals(List.of(breastCancerScreeningFailure), List.of(oralFailure.getSuppressed()));
        assertContextsCleared();
    }

    @Test
    public void mainJobChecksDiabetesScreeningsAfterBreastOnes() {
        mainJob().execute(config("Tanuh_UAT_Local"));

        InOrder order = inOrder(worker, breastCancerScreeningWorker, diabetesScreeningWorker, healthCheckService);
        order.verify(worker).processNew();
        order.verify(breastCancerScreeningWorker).processNew();
        order.verify(diabetesScreeningWorker).processNew();
        order.verify(healthCheckService).success("tanuh_uat_local");
    }

    // The diabetes pass shares nothing with the others either, so it still runs when breast fails; the run fails, with the
    // first failure reported and the later one attached.
    @Test
    public void aFailedBreastPassStillChecksDiabetesScreeningsAndFailsTheRun() {
        IllegalStateException breastCancerScreeningFailure = new IllegalStateException("No TanuhBreastCancerScreening cursor row for this organisation. Run its setup script.");
        IllegalStateException diabetesScreeningFailure = new IllegalStateException("No TanuhDiabetesScreening cursor row for this organisation. Run its setup script.");
        doThrow(breastCancerScreeningFailure).when(breastCancerScreeningWorker).processNew();
        doThrow(diabetesScreeningFailure).when(diabetesScreeningWorker).processNew();

        mainJob().execute(config("Tanuh_UAT_Local"));

        verify(diabetesScreeningWorker).processNew();
        verify(healthCheckService).failure("tanuh_uat_local");
        verify(healthCheckService, never()).success(anyString());
        verify(bugsnag).notify(breastCancerScreeningFailure);
        assertEquals(List.of(diabetesScreeningFailure), List.of(breastCancerScreeningFailure.getSuppressed()));
        assertContextsCleared();
    }

    @Test
    public void aFailedDiabetesPassFailsTheRunAfterOralAndBreast() {
        IllegalStateException diabetesScreeningFailure = new IllegalStateException("No TanuhType1DiabetesScreening cursor row for this organisation. Run its setup script.");
        doThrow(diabetesScreeningFailure).when(diabetesScreeningWorker).processNew();

        mainJob().execute(config("Tanuh_UAT_Local"));

        verify(worker).processNew();
        verify(breastCancerScreeningWorker).processNew();
        verify(healthCheckService).failure("tanuh_uat_local");
        verify(healthCheckService, never()).success(anyString());
        verify(bugsnag).notify(diabetesScreeningFailure);
        assertContextsCleared();
    }

    @Test
    public void mainJobPingsFailureReportsAndClearsWhenTheRunFails() {
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, diabetesScreeningWorker, conceptsLoader, failures);
        RuntimeException failure = new RuntimeException("sign-in refused");
        when(sessionFactory.createSession()).thenThrow(failure);

        job.execute(config("Tanuh_UAT_Local"));

        verify(healthCheckService).failure("tanuh_uat_local");
        verify(healthCheckService, never()).success(anyString());
        verify(bugsnag).notify(failure);
        assertContextsCleared();
    }

    @Test
    public void mainJobClearsItsContextsWhenWorkAfterSetupFails() {
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, diabetesScreeningWorker, conceptsLoader, failures);
        RuntimeException failure = new RuntimeException("scoring failed");
        doThrow(failure).when(healthCheckService).success("tanuh_uat_local");

        job.execute(config("Tanuh_UAT_Local"));

        verify(healthCheckService).failure("tanuh_uat_local");
        verify(bugsnag).notify(failure);
        assertContextsCleared();
    }

    @Test
    public void mainJobPingsFailureWhenTheWorkerThrows() {
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, diabetesScreeningWorker, conceptsLoader, failures);
        IllegalStateException failure = new IllegalStateException("No TanuhOralScreening cursor row for this organisation. Run its setup script.");
        doThrow(failure).when(worker).processNew();

        job.execute(config("Tanuh_UAT_Local"));

        verify(healthCheckService).failure("tanuh_uat_local");
        verify(healthCheckService, never()).success(anyString());
        verify(bugsnag).notify(failure);
        assertContextsCleared();
    }

    @Test
    public void errorJobRetriesInItsOrganisationsContextAndPingsTheErrorCheck() {
        AvniTanuhErrorJob job = new AvniTanuhErrorJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, retryWorker, conceptsLoader, failures);
        List<String> seen = recordContextsWhenPinged("tanuh_prod_local-error");
        List<String> seenByRetries = new ArrayList<>();
        when(retryWorker.processWaiting()).thenAnswer(invocation -> {
            seenByRetries.add(IntegrationContext.get().getName());
            seenByRetries.add(contextProvider.get().getIntegrationSystem().getName());
            return true;
        });

        job.execute(config("Tanuh_Prod_Local"));

        assertEquals(List.of("Tanuh_Prod_Local", "Tanuh_Prod_Local"), seen);
        assertEquals(List.of("Tanuh_Prod_Local", "Tanuh_Prod_Local"), seenByRetries);
        verify(healthCheckService, never()).failure(anyString());
        assertContextsCleared();
    }

    @Test
    public void errorJobPingsFailureWhenAnyRetryFailed() {
        AvniTanuhErrorJob job = new AvniTanuhErrorJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, retryWorker, conceptsLoader, failures);
        when(retryWorker.processWaiting()).thenReturn(false);

        job.execute(config("Tanuh_Prod_Local"));

        verify(healthCheckService).failure("tanuh_prod_local-error");
        verify(healthCheckService, never()).success(anyString());
        verifyNoInteractions(bugsnag);
        assertContextsCleared();
    }

    @Test
    public void errorJobPingsFailureAndReportsWhenTheRetriesThrow() {
        AvniTanuhErrorJob job = new AvniTanuhErrorJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, retryWorker, conceptsLoader, failures);
        RuntimeException failure = new RuntimeException("error records unreadable");
        when(retryWorker.processWaiting()).thenThrow(failure);

        job.execute(config("Tanuh_Prod_Local"));

        verify(healthCheckService).failure("tanuh_prod_local-error");
        verify(bugsnag).notify(failure);
        assertContextsCleared();
    }

    @Test
    public void errorJobPingsTheErrorCheckWhenTheRunFails() {
        AvniTanuhErrorJob job = new AvniTanuhErrorJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, retryWorker, conceptsLoader, failures);
        RuntimeException failure = new RuntimeException("sign-in refused");
        when(sessionFactory.createSession()).thenThrow(failure);

        job.execute(config("Tanuh_Prod_Local"));

        verify(healthCheckService).failure("tanuh_prod_local-error");
        verify(bugsnag).notify(failure);
        verifyNoInteractions(retryWorker);
        assertContextsCleared();
    }

    @Test
    public void mappingRowsThatCannotBeReadFailTheRunBeforeAnyWork() {
        when(conceptsLoader.load(any())).thenThrow(new IllegalStateException("[tanuh_uat_local] Tanuh mapping: no row for qc_status"));
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, diabetesScreeningWorker, conceptsLoader, failures);

        job.execute(config("tanuh_uat_local"));

        verify(healthCheckService).failure("tanuh_uat_local");
        verify(bugsnag).notify(any(IllegalStateException.class));
        verifyNoInteractions(worker);
        assertContextsCleared();
    }

    private AvniTanuhMainJob mainJob() {
        return new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, diabetesScreeningWorker, conceptsLoader, failures);
    }

    private AvniTanuhErrorJob errorJob() {
        return new AvniTanuhErrorJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, retryWorker, conceptsLoader, failures);
    }

    private long errorsWithAStackTrace() {
        return errors.stream().filter(e -> e.getThrowableInformation() != null).count();
    }

    // Production throws a new exception each run, so each stub answers with a fresh one.
    private void conceptsFailWith(String... messages) {
        int[] run = {0};
        when(conceptsLoader.load(any())).thenAnswer(invocation -> {
            String message = messages[Math.min(run[0]++, messages.length - 1)];
            if (message == null) return TanuhConceptsFixture.defaults();
            throw new IllegalStateException(message);
        });
    }

    private static final String NO_ROW = "[tanuh_uat_local] Tanuh mapping: no row for qc_status";
    private static final String OTHER_FAULT = "[tanuh_uat_local] Tanuh mapping: blank name for photo";

    @Test
    public void aFailureThatRepeatsIsReportedOnceAndLoggedInOneLineAfter() {
        conceptsFailWith(NO_ROW);
        for (int i = 0; i < 3; i++) mainJob().execute(config("tanuh_uat_local"));

        verify(bugsnag, times(1)).notify(any(Throwable.class));
        verify(healthCheckService, times(3)).failure("tanuh_uat_local");
        assertEquals(3, errors.size());
        assertEquals(1, errorsWithAStackTrace());
        errors.stream().filter(e -> e.getThrowableInformation() == null).forEach(e -> {
            assertTrue(e.getRenderedMessage().contains("the same failure it reported in full at"));
            assertTrue(e.getRenderedMessage().contains("no row for qc_status"));
        });
    }

    @Test
    public void aChangedFailureIsReportedAgain() {
        conceptsFailWith(NO_ROW, OTHER_FAULT);
        mainJob().execute(config("tanuh_uat_local"));
        mainJob().execute(config("tanuh_uat_local"));

        verify(bugsnag, times(2)).notify(any(Throwable.class));
        assertEquals(2, errorsWithAStackTrace());
    }

    @Test
    public void aFailureAfterARunThatGotThroughIsReportedAgain() {
        conceptsFailWith(NO_ROW, null, NO_ROW);
        for (int i = 0; i < 3; i++) mainJob().execute(config("tanuh_uat_local"));

        verify(bugsnag, times(2)).notify(any(Throwable.class));
    }

    @Test
    public void eachOrganisationReportsItsOwnFirstFailure() {
        conceptsFailWith("same text");
        mainJob().execute(config("Tanuh_UAT_Local"));
        mainJob().execute(config("Tanuh_Prod_Local"));

        verify(bugsnag, times(2)).notify(any(Throwable.class));
    }

    @Test
    public void theMainAndRetryJobsOfOneOrganisationEachReportOnce() {
        conceptsFailWith(NO_ROW);
        for (int i = 0; i < 2; i++) {
            mainJob().execute(config("tanuh_uat_local"));
            errorJob().execute(config("tanuh_uat_local"));
        }

        verify(bugsnag, times(2)).notify(any(Throwable.class));
        verify(healthCheckService, times(2)).failure("tanuh_uat_local");
        verify(healthCheckService, times(2)).failure("tanuh_uat_local-error");
    }

    @Test
    public void aRetryRunThatLeavesScreeningsWaitingStillCountsAsGettingThrough() {
        int[] run = {0};
        when(retryWorker.processWaiting()).thenAnswer(invocation -> {
            if (run[0]++ == 1) return false;
            throw new RuntimeException("error records unreadable");
        });
        for (int i = 0; i < 3; i++) errorJob().execute(config("Tanuh_Prod_Local"));

        verify(bugsnag, times(2)).notify(any(Throwable.class));
    }

    @Test
    public void bothPassesFailingTheSameWayEveryRunAreReportedOnce() {
        String[] breastFault = {"fault Y"};
        doAnswer(invocation -> {
            throw new IllegalStateException("fault X");
        }).when(worker).processNew();
        doAnswer(invocation -> {
            throw new IllegalStateException(breastFault[0]);
        }).when(breastCancerScreeningWorker).processNew();

        mainJob().execute(config("tanuh_uat_local"));
        mainJob().execute(config("tanuh_uat_local"));
        verify(bugsnag, times(1)).notify(any(Throwable.class));

        breastFault[0] = "fault Z";
        mainJob().execute(config("tanuh_uat_local"));
        verify(bugsnag, times(2)).notify(any(Throwable.class));
    }

    private void advance(Duration d) {
        now[0] = Clock.fixed(now[0].instant().plus(d), ZoneOffset.UTC);
    }

    @Test
    public void aRefusedSignInThatDiffersOnlyByRequestIdIsARepeat() {
        Answer<Object> refused = invocation -> {
            throw new RuntimeException("Incorrect username or password. (Service: AWSCognitoIdentityProvider; Status Code: 400; "
                    + "Error Code: NotAuthorizedException; Request ID: " + UUID.randomUUID() + "; Proxy: null)");
        };
        doAnswer(refused).when(worker).processNew();
        doAnswer(refused).when(breastCancerScreeningWorker).processNew();
        mainJob().execute(config("tanuh_uat_local"));
        mainJob().execute(config("tanuh_uat_local"));

        verify(bugsnag, times(1)).notify(any(Throwable.class));
    }

    @Test
    public void aRepeatLineIsCutTo300Characters() {
        conceptsFailWith("x".repeat(1000));
        mainJob().execute(config("tanuh_uat_local"));
        mainJob().execute(config("tanuh_uat_local"));

        String prefix = "Tanuh Main Job Errored: tanuh_uat_local, the same failure it reported in full at " + T + ": ";
        String repeat = errors.get(1).getRenderedMessage();
        assertEquals(prefix.length() + 300 + 3, repeat.length());
        assertTrue(repeat.endsWith("..."));
    }

    @Test
    public void aFailureStillRepeatingSixHoursAfterItsFullReportIsReportedInFullAgain() {
        conceptsFailWith(NO_ROW);
        mainJob().execute(config("tanuh_uat_local"));
        advance(Duration.ofHours(5).plusMinutes(59));
        mainJob().execute(config("tanuh_uat_local"));
        verify(bugsnag, times(1)).notify(any(Throwable.class));
        assertEquals(1, errorsWithAStackTrace());

        advance(Duration.ofMinutes(1));
        mainJob().execute(config("tanuh_uat_local"));
        verify(bugsnag, times(2)).notify(any(Throwable.class));
        assertEquals(2, errorsWithAStackTrace());
        assertNotNull(errors.get(2).getThrowableInformation());

        mainJob().execute(config("tanuh_uat_local"));
        verify(bugsnag, times(2)).notify(any(Throwable.class));
        assertEquals(2, errorsWithAStackTrace());
    }

    @Test
    public void aRepeatLineNamesWhenTheFailureWasReportedInFull() {
        conceptsFailWith(NO_ROW);
        mainJob().execute(config("tanuh_uat_local"));
        advance(Duration.ofMinutes(10));
        mainJob().execute(config("tanuh_uat_local"));

        assertTrue(errors.get(1).getRenderedMessage().contains(T.toString()));
    }

    @Test
    public void aChangedCauseUnderTheSameMessageIsReportedAgain() {
        String[] cause = {"Connection refused"};
        when(conceptsLoader.load(any())).thenAnswer(invocation -> {
            throw new RuntimeException("Could not open JPA EntityManager", new RuntimeException(cause[0]));
        });
        mainJob().execute(config("tanuh_uat_local"));
        cause[0] = "password authentication failed";
        mainJob().execute(config("tanuh_uat_local"));

        verify(bugsnag, times(2)).notify(any(Throwable.class));
    }

    @Test
    public void theRetryJobRepeatsWithinSixHoursAndReportsAgainAfter() {
        when(retryWorker.processWaiting()).thenAnswer(invocation -> {
            throw new RuntimeException("error records unreadable");
        });
        errorJob().execute(config("Tanuh_Prod_Local"));
        advance(Duration.ofHours(5).plusMinutes(59));
        errorJob().execute(config("Tanuh_Prod_Local"));
        verify(bugsnag, times(1)).notify(any(Throwable.class));
        assertTrue(errors.get(1).getRenderedMessage().startsWith("Tanuh Error Job Errored: Tanuh_Prod_Local, the same failure it reported in full at " + T));

        advance(Duration.ofMinutes(1));
        errorJob().execute(config("Tanuh_Prod_Local"));
        verify(bugsnag, times(2)).notify(any(Throwable.class));
        errorJob().execute(config("Tanuh_Prod_Local"));
        verify(bugsnag, times(2)).notify(any(Throwable.class));
    }
}
