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
import org.avni_integration_service.tanuh.worker.OralScreeningWorker;
import org.avni_integration_service.tanuh.worker.TanuhScreeningRetryWorker;
import org.avni_integration_service.util.HealthCheckService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    private TanuhScreeningRetryWorker retryWorker;
    @Mock
    private TanuhConceptsLoader conceptsLoader;
    private final TanuhContextProvider contextProvider = new TanuhContextProvider();

    @BeforeEach
    public void loadNames() {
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
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, conceptsLoader);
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
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, conceptsLoader);

        job.execute(config("Tanuh_UAT_Local"));

        InOrder order = inOrder(worker, breastCancerScreeningWorker, healthCheckService);
        order.verify(worker).processNew();
        order.verify(breastCancerScreeningWorker).processNew();
        order.verify(healthCheckService).success("tanuh_uat_local");
    }

    // The two passes share nothing, so the breast cancer screenings are still checked when the oral pass fails; the run fails.
    @Test
    public void aFailedOralPassStillChecksBreastCancerScreeningsAndFailsTheRun() {
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, conceptsLoader);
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
    public void mainJobPingsFailureReportsAndClearsWhenTheRunFails() {
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, conceptsLoader);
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
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, conceptsLoader);
        RuntimeException failure = new RuntimeException("scoring failed");
        doThrow(failure).when(healthCheckService).success("tanuh_uat_local");

        job.execute(config("Tanuh_UAT_Local"));

        verify(healthCheckService).failure("tanuh_uat_local");
        verify(bugsnag).notify(failure);
        assertContextsCleared();
    }

    @Test
    public void mainJobPingsFailureWhenTheWorkerThrows() {
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, conceptsLoader);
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
        AvniTanuhErrorJob job = new AvniTanuhErrorJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, retryWorker, conceptsLoader);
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
        AvniTanuhErrorJob job = new AvniTanuhErrorJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, retryWorker, conceptsLoader);
        when(retryWorker.processWaiting()).thenReturn(false);

        job.execute(config("Tanuh_Prod_Local"));

        verify(healthCheckService).failure("tanuh_prod_local-error");
        verify(healthCheckService, never()).success(anyString());
        verifyNoInteractions(bugsnag);
        assertContextsCleared();
    }

    @Test
    public void errorJobPingsFailureAndReportsWhenTheRetriesThrow() {
        AvniTanuhErrorJob job = new AvniTanuhErrorJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, retryWorker, conceptsLoader);
        RuntimeException failure = new RuntimeException("error records unreadable");
        when(retryWorker.processWaiting()).thenThrow(failure);

        job.execute(config("Tanuh_Prod_Local"));

        verify(healthCheckService).failure("tanuh_prod_local-error");
        verify(bugsnag).notify(failure);
        assertContextsCleared();
    }

    @Test
    public void errorJobPingsTheErrorCheckWhenTheRunFails() {
        AvniTanuhErrorJob job = new AvniTanuhErrorJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, retryWorker, conceptsLoader);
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
        AvniTanuhMainJob job = new AvniTanuhMainJob(bugsnag, healthCheckService, sessionFactory, avniHttpClient, contextProvider, worker, breastCancerScreeningWorker, conceptsLoader);

        job.execute(config("tanuh_uat_local"));

        verify(healthCheckService).failure("tanuh_uat_local");
        verify(bugsnag).notify(any(IllegalStateException.class));
        verifyNoInteractions(worker);
        assertContextsCleared();
    }
}
