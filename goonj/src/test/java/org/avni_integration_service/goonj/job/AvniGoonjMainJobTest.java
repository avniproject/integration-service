package org.avni_integration_service.goonj.job;

import com.bugsnag.Bugsnag;
import org.avni_integration_service.avni.client.AvniHttpClient;
import org.avni_integration_service.goonj.config.GoonjAvniSessionFactory;
import org.avni_integration_service.goonj.config.GoonjConfig;
import org.avni_integration_service.goonj.config.GoonjContextProvider;
import org.avni_integration_service.goonj.worker.AvniGoonjErrorRecordsWorker;
import org.avni_integration_service.goonj.worker.avni.ActivityWorker;
import org.avni_integration_service.goonj.worker.avni.AvniDemandWorker;
import org.avni_integration_service.goonj.worker.avni.DispatchReceiptWorker;
import org.avni_integration_service.goonj.worker.avni.DistributionWorker;
import org.avni_integration_service.goonj.worker.goonj.DemandWorker;
import org.avni_integration_service.goonj.worker.goonj.DispatchAddressWorker;
import org.avni_integration_service.goonj.worker.goonj.DispatchWorker;
import org.avni_integration_service.goonj.worker.goonj.InventoryWorker;
import org.avni_integration_service.integration_data.context.ContextIntegrationSystem;
import org.avni_integration_service.integration_data.domain.error.ErrorTypeFollowUpStep;
import org.avni_integration_service.util.HealthCheckService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.HashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class AvniGoonjMainJobTest {
    private static final String SLUG = "goonj";

    @Mock private DemandWorker demandWorker;
    @Mock private DispatchWorker dispatchWorker;
    @Mock private DispatchReceiptWorker dispatchReceiptWorker;
    @Mock private DistributionWorker distributionWorker;
    @Mock private ActivityWorker activityWorker;
    @Mock private InventoryWorker inventoryWorker;
    @Mock private DispatchAddressWorker dispatchAddressWorker;
    @Mock private AvniDemandWorker avniDemandWorker;
    @Mock private AvniGoonjErrorRecordsWorker errorRecordsWorker;
    @Mock private Bugsnag bugsnag;
    @Mock private AvniHttpClient avniHttpClient;
    @Mock private HealthCheckService healthCheckService;
    @Mock private GoonjAvniSessionFactory goonjAvniSessionFactory;
    @Mock private GoonjContextProvider goonjContextProvider;
    @Mock private GoonjConfig goonjConfig;
    @Mock private ContextIntegrationSystem integrationSystem;

    @InjectMocks
    private AvniGoonjMainJob job;

    @BeforeEach
    public void setUp() {
        when(goonjConfig.getTasks()).thenReturn("all");
        when(goonjConfig.getIntegrationSystem()).thenReturn(integrationSystem);
        when(integrationSystem.getName()).thenReturn("Goonj");
        Map<ErrorTypeFollowUpStep, Long> noNewErrors = new HashMap<>();
        for (ErrorTypeFollowUpStep step : ErrorTypeFollowUpStep.values()) noNewErrors.put(step, 0L);
        when(errorRecordsWorker.evaluateNewErrors()).thenReturn(noNewErrors);
    }

    @Test
    public void reportsSuccessWhenAllTasksSucceed() {
        job.execute(goonjConfig);

        verify(healthCheckService).success(SLUG);
        verify(healthCheckService, never()).failure(anyString());
    }

    @Test
    public void reportsFailureWhenATaskFails() throws Exception {
        doThrow(new RuntimeException("invalid_client_id")).when(demandWorker).performAllProcesses();

        job.execute(goonjConfig);

        verify(healthCheckService).failure(SLUG);
        verify(healthCheckService, never()).success(anyString());
    }

    @Test
    public void runsRemainingTasksWhenAnEarlierTaskFails() throws Exception {
        doThrow(new RuntimeException("invalid_client_id")).when(demandWorker).performAllProcesses();

        job.execute(goonjConfig);

        verify(activityWorker).performAllProcesses();
        verify(distributionWorker).performAllProcesses();
        verify(inventoryWorker).performAllProcesses();
    }
}
