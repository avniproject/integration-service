package org.avni_integration_service.rwb.worker;

import org.avni_integration_service.rwb.config.RwbConfig;
import org.avni_integration_service.rwb.config.RwbContextProvider;
import org.avni_integration_service.rwb.service.RwbUserNudgeErrorService;
import org.avni_integration_service.rwb.service.RwbUserNudgeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class RWBUsersNudgeWorkerTest {
    @Mock private RwbUserNudgeService rwbUserNudgeService;
    @Mock private RwbUserNudgeErrorService rwbUserNudgeErrorService;
    @Mock private RwbContextProvider rwbContextProvider;
    @Mock private RwbConfig rwbConfig;

    @InjectMocks
    private RWBUsersNudgeWorker worker;

    @BeforeEach
    public void setUp() {
        Map<String, String> queryToFlowId = new LinkedHashMap<>();
        queryToFlowId.put("Nudge to register WO", "36876");
        queryToFlowId.put("Nudge for Endline", "36879");
        queryToFlowId.put("Certificate delivery", "32498");
        when(rwbContextProvider.get()).thenReturn(rwbConfig);
        when(rwbConfig.getQueryToFlowIdMap()).thenReturn(queryToFlowId);
    }

    @Test
    public void runsEveryQueryWhenNoneFails() {
        when(rwbUserNudgeService.getUsersForQuery(anyString(), anyString())).thenReturn(Collections.emptyList());

        assertDoesNotThrow(() -> worker.processUsers());

        verify(rwbUserNudgeService, times(3)).getUsersForQuery(anyString(), anyString());
    }

    @Test
    public void runsTheQueriesAfterAFailedOneAndThenReportsTheFailure() {
        when(rwbUserNudgeService.getUsersForQuery(anyString(), anyString())).thenReturn(Collections.emptyList());
        when(rwbUserNudgeService.getUsersForQuery("Nudge for Endline", "36879"))
                .thenThrow(new RuntimeException("Query took more time to return the result"));

        RuntimeException thrown = assertThrows(RuntimeException.class, () -> worker.processUsers());

        verify(rwbUserNudgeService).getUsersForQuery("Certificate delivery", "32498");
        assertTrue(thrown.getMessage().contains("Nudge for Endline"));
    }
}
