package org.avni_integration_service.goonj.worker.avni;

import org.apache.log4j.Logger;
import org.avni_integration_service.avni.client.AvniHttpClient;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.avni.repository.AvniIgnoredConceptsRepository;
import org.avni_integration_service.avni.repository.AvniSubjectRepository;
import org.avni_integration_service.goonj.GoonjEntityType;
import org.avni_integration_service.goonj.GoonjErrorType;
import org.avni_integration_service.goonj.config.GoonjContextProvider;
import org.avni_integration_service.goonj.domain.DemandConstants;
import org.avni_integration_service.goonj.repository.DemandRepository;
import org.avni_integration_service.goonj.service.AvniGoonjErrorService;
import org.avni_integration_service.integration_data.repository.IntegratingEntityStatusRepository;
import org.avni_integration_service.integration_data.service.error.ErrorClassifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Sends Demands registered in Avni to Salesforce, on every save. Salesforce rejects the upsert once the Demand
 * is assigned to a Processing Center.
 */
@Component
public class AvniDemandWorker extends SubjectWorker {
    private static final Logger logger = Logger.getLogger(AvniDemandWorker.class);
    private final DemandRepository demandRepository;
    private final AvniHttpClient avniHttpClient;
    private final AvniGoonjErrorService avniGoonjErrorService;
    private String integrationUserName;

    @Autowired
    public AvniDemandWorker(AvniSubjectRepository avniSubjectRepository,
                            AvniIgnoredConceptsRepository avniIgnoredConceptsRepository,
                            AvniGoonjErrorService avniGoonjErrorService,
                            IntegratingEntityStatusRepository integrationEntityStatusRepository,
                            DemandRepository demandRepository,
                            AvniHttpClient avniHttpClient,
                            ErrorClassifier errorClassifier,
                            GoonjContextProvider goonjContextProvider) {
        super(avniSubjectRepository, avniIgnoredConceptsRepository,
                avniGoonjErrorService, integrationEntityStatusRepository,
                GoonjErrorType.AvniDemandAttributesMismatch, GoonjEntityType.AvniDemand, DemandConstants.DEMAND_SUBJECT_TYPE,
                logger, errorClassifier, goonjContextProvider);
        this.demandRepository = demandRepository;
        this.avniHttpClient = avniHttpClient;
        this.avniGoonjErrorService = avniGoonjErrorService;
    }

    @Override
    protected void createSubject(Subject subject) {
        syncSubjectToGoonj(subject, demandRepository, DemandConstants.RESPONSE_DEMAND_ID);
    }

    /**
     * Demands that started in Salesforce were created in Avni by the Demand pull, i.e. by the integration user.
     * They are never sent back. Nor is a change the pull itself made (writing the Salesforce code and statuses
     * onto a Demand created in Avni): sending it would change Salesforce, which the pull picks up again, and so on.
     * Unless a user's earlier edit failed to send: the write-back can land before the retry, and skipping then
     * would clear the error and lose the edit.
     */
    @Override
    protected boolean shouldSkip(Subject subject) {
        String integrationUser = getIntegrationUserName();
        if (integrationUser.equals(subject.getCreatedBy())) return true;
        return integrationUser.equals(subject.getLastModifiedBy())
                && !avniGoonjErrorService.hasError(subject.getUuid(), GoonjEntityType.AvniDemand);
    }

    /* The audit block on a subject names users by username (as Avni stores it), so it is read from Avni rather than config */
    private String getIntegrationUserName() {
        if (integrationUserName == null) {
            Map<String, Object> me = avniHttpClient.get("/me", Map.class).getBody();
            if (me == null || me.get("username") == null)
                throw new IllegalStateException("Could not find the integration user's username in Avni");
            integrationUserName = (String) me.get("username");
        }
        return integrationUserName;
    }
}
