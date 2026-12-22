package org.avni_integration_service.goonj.worker.avni;

import org.avni_integration_service.avni.client.AvniHttpClient;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.avni.repository.AvniIgnoredConceptsRepository;
import org.avni_integration_service.avni.repository.AvniSubjectRepository;
import org.avni_integration_service.goonj.GoonjEntityType;
import org.avni_integration_service.goonj.config.GoonjContextProvider;
import org.avni_integration_service.goonj.repository.DemandRepository;
import org.avni_integration_service.goonj.service.AvniGoonjErrorService;
import org.avni_integration_service.integration_data.repository.IntegratingEntityStatusRepository;
import org.avni_integration_service.integration_data.service.error.ErrorClassifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/* Which Demands the push leaves alone: the audit block names users by username */
public class AvniDemandWorkerTest {
    private static final String INTEGRATION_USER = "integration@goonj";
    private AvniDemandWorker worker;
    private AvniGoonjErrorService errorService;

    @BeforeEach
    public void setUp() {
        AvniHttpClient avniHttpClient = mock(AvniHttpClient.class);
        when(avniHttpClient.get(eq("/me"), eq(Map.class))).thenReturn(ResponseEntity.ok(Map.of("name", "Goonj Integration", "username", INTEGRATION_USER)));
        errorService = mock(AvniGoonjErrorService.class);
        worker = new AvniDemandWorker(mock(AvniSubjectRepository.class), mock(AvniIgnoredConceptsRepository.class),
                errorService, mock(IntegratingEntityStatusRepository.class), mock(DemandRepository.class),
                avniHttpClient, mock(ErrorClassifier.class), mock(GoonjContextProvider.class));
    }

    @Test
    public void demandEnteredByAUserIsSent() {
        assertFalse(worker.shouldSkip(demand("poc@goonj", "poc@goonj")));
    }

    @Test
    public void demandPulledFromSalesforceIsNotSentBack() {
        assertTrue(worker.shouldSkip(demand(INTEGRATION_USER, INTEGRATION_USER)));
    }

    @Test
    public void salesforceCodeWrittenOntoAnAvniDemandIsNotSentBack() {
        assertTrue(worker.shouldSkip(demand("poc@goonj", INTEGRATION_USER)));
    }

    /* A user's edit failed to send, then Salesforce assigned the Demand and the pull wrote the status back before the retry */
    @Test
    public void failedEditIsRetriedAfterTheWriteBack() {
        Subject demand = demand("poc@goonj", INTEGRATION_USER);
        demand.setUuid("demand-uuid");
        when(errorService.hasError("demand-uuid", GoonjEntityType.AvniDemand)).thenReturn(true);

        assertFalse(worker.shouldSkip(demand));
    }

    @Test
    public void displayNameIsNotMistakenForTheIntegrationUser() {
        assertFalse(worker.shouldSkip(demand("Goonj Integration", "Goonj Integration")));
    }

    private static Subject demand(String createdBy, String lastModifiedBy) {
        Subject subject = new Subject();
        subject.set("audit", Map.of("Created by", createdBy, "Last modified by", lastModifiedBy));
        return subject;
    }
}
