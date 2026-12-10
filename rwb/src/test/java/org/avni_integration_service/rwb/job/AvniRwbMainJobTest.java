package org.avni_integration_service.rwb.job;

import com.bugsnag.Bugsnag;
import org.avni_integration_service.avni.client.AvniHttpClient;
import org.avni_integration_service.integration_data.context.ContextIntegrationSystem;
import org.avni_integration_service.rwb.config.RwbAvniSessionFactory;
import org.avni_integration_service.rwb.config.RwbConfig;
import org.avni_integration_service.rwb.config.RwbContextProvider;
import org.avni_integration_service.rwb.worker.RWBUsersNudgeWorker;
import org.avni_integration_service.util.HealthCheckService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class AvniRwbMainJobTest {
    @Mock private Bugsnag bugsnag;
    @Mock private HealthCheckService healthCheckService;
    @Mock private RwbAvniSessionFactory rwbAvniSessionFactory;
    @Mock private AvniHttpClient avniHttpClient;
    @Mock private RwbContextProvider rwbContextProvider;
    @Mock private RWBUsersNudgeWorker rwbUsersNudgeWorker;
    @Mock private RwbConfig rwbConfig;
    @Mock private ContextIntegrationSystem integrationSystem;

    @InjectMocks
    private AvniRwbMainJob job;

    @BeforeEach
    public void setUp() {
        when(rwbConfig.getIntegrationSystem()).thenReturn(integrationSystem);
        when(integrationSystem.getName()).thenReturn("gdgs25-26");
    }

    @Test
    public void reportsSuccessToTheOrganisationsOwnCheck() {
        job.execute(rwbConfig);

        verify(healthCheckService).success("rwb-gdgs25-26");
        verify(healthCheckService, never()).failure(anyString());
    }

    @Test
    public void reportsFailureToTheOrganisationsOwnCheck() {
        doThrow(new RuntimeException("Queries failed: Nudge for Endline")).when(rwbUsersNudgeWorker).processUsers();

        job.execute(rwbConfig);

        verify(healthCheckService).failure("rwb-gdgs25-26");
        verify(healthCheckService, never()).success(anyString());
    }

    @Test
    public void slugIsLowerCased() {
        assertEquals("rwb-rwbngos26_27uat", AvniRwbMainJob.healthCheckSlug("RWBNGOS26_27UAT"));
    }
}
