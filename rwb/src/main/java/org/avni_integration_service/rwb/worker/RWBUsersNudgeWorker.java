package org.avni_integration_service.rwb.worker;

import org.apache.log4j.Logger;
import org.avni_integration_service.avni.domain.SendMessageResponse;
import org.avni_integration_service.rwb.dto.NudgeUserRequestDTO;
import org.avni_integration_service.rwb.config.RwbContextProvider;
import org.avni_integration_service.rwb.service.RwbUserNudgeErrorService;
import org.avni_integration_service.rwb.service.RwbUserNudgeService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class RWBUsersNudgeWorker {
    private static final Logger logger = Logger.getLogger(RWBUsersNudgeWorker.class);
    private final RwbUserNudgeService rwbUserNudgeService;
    private final RwbUserNudgeErrorService rwbUserNudgeErrorService;
    private final RwbContextProvider rwbContextProvider;

    public RWBUsersNudgeWorker(RwbUserNudgeService rwbUserNudgeService, RwbUserNudgeErrorService rwbUserNudgeErrorService, RwbContextProvider rwbContextProvider) {
        this.rwbUserNudgeService = rwbUserNudgeService;
        this.rwbUserNudgeErrorService = rwbUserNudgeErrorService;
        this.rwbContextProvider = rwbContextProvider;
    }

    public void processUsers() {
        List<String> failedQueries = new ArrayList<>();
        rwbContextProvider.get().getQueryToFlowIdMap().forEach((queryName, flowId) -> {
            logger.info(String.format("Processing flow %s for query '%s'", flowId, queryName));
            // A query that times out must not stop the flows after it in the same run
            try {
                List<NudgeUserRequestDTO> users = rwbUserNudgeService.getUsersForQuery(queryName, flowId);
                users.forEach(dto -> processUser(dto, flowId));
            } catch (Exception exception) {
                logger.error(String.format("Query '%s' for flow %s failed", queryName, flowId), exception);
                failedQueries.add(queryName);
            }
        });
        if (!failedQueries.isEmpty())
            throw new RuntimeException(String.format("Queries failed: %s", String.join(", ", failedQueries)));
    }

    private void processUser(NudgeUserRequestDTO nudgeUserRequestDTO, String flowId) {
        try {
            SendMessageResponse sendMessageResponse = rwbUserNudgeService.nudgeUser(nudgeUserRequestDTO, flowId);
            rwbUserNudgeErrorService.saveUserNudgeStatus(nudgeUserRequestDTO.getUserId(), sendMessageResponse);
        } catch (Exception exception) {
            rwbUserNudgeErrorService.saveUserNudgeError(nudgeUserRequestDTO.getUserId(), exception);
        }
    }
}
