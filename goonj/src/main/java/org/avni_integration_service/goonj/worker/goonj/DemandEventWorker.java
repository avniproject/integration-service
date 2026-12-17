package org.avni_integration_service.goonj.worker.goonj;

import org.apache.log4j.Logger;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.avni.repository.AvniSubjectRepository;
import org.avni_integration_service.avni.worker.ErrorRecordWorker;
import org.avni_integration_service.goonj.GoonjEntityType;
import org.avni_integration_service.goonj.GoonjErrorType;
import org.avni_integration_service.goonj.config.GoonjContextProvider;
import org.avni_integration_service.goonj.domain.Demand;
import org.avni_integration_service.goonj.service.AvniGoonjErrorService;
import org.avni_integration_service.goonj.service.DemandService;
import org.avni_integration_service.integration_data.repository.IntegratingEntityStatusRepository;
import org.avni_integration_service.integration_data.service.error.ErrorClassifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class DemandEventWorker extends GoonjEventWorker implements ErrorRecordWorker {
    private static final Logger logger = Logger.getLogger(DemandEventWorker.class);
    private static final String IS_CREATED_FROM_AVNI_FIELD = "IsCreatedFromAvni";
    private static final String SOURCE_ID_FIELD = "SourceId";
    private final DemandService demandService;
    private final AvniSubjectRepository avniSubjectRepository;

    @Autowired
    public DemandEventWorker(DemandService demandService, AvniGoonjErrorService avniGoonjErrorService,
                             AvniSubjectRepository avniSubjectRepository, IntegratingEntityStatusRepository integratingEntityStatusRepository,
                             ErrorClassifier errorClassifier, GoonjContextProvider goonjContextProvider) {
        super(avniGoonjErrorService, integratingEntityStatusRepository, GoonjEntityType.Demand, errorClassifier, goonjContextProvider);
        this.demandService = demandService;
        this.avniSubjectRepository = avniSubjectRepository;
    }

    @Override
    public void process(Map<String, Object> event, boolean updateSyncStatus) throws Exception {
        try {
            processDemand(event);
            updateErrorRecordAndSyncStatus(event, updateSyncStatus, (String) event.get("DemandId"));
        } catch (Exception e) {
            handleError(event, e, "DemandId", GoonjErrorType.DemandAttributesMismatch, updateSyncStatus);
        }
    }

    private void processDemand(Map<String, Object> demandResponse) {
        logger.debug(String.format("Processing demand: name %s || uuid %s", demandResponse.get("DemandName"), demandResponse.get("DemandId")));
        Demand demand = Demand.from(demandResponse);
        if (isCreatedFromAvni(demandResponse)) {
            /* Already in Avni under its own UUID (the SourceId). Creating it by External ID would duplicate it,
               so only the Salesforce code, ID and statuses are written onto it */
            String avniUuid = (String) demandResponse.get(SOURCE_ID_FIELD);
            Subject avniDemand = avniSubjectRepository.getSubject(avniUuid);
            if (avniDemand == null)
                throw new RuntimeException(String.format("Avni demand %s, which Salesforce demand %s was created from, not found", avniUuid, demandResponse.get("DemandId")));
            Map<String, Object> link = demand.avniDemandLink();
            /* Salesforce returns the latest demand again on every run; writing unchanged values would only touch the Avni record */
            List<String> changes = Demand.linkChanges(avniDemand, link);
            if (changes.isEmpty()) return;
            logger.info(String.format("Linking demand %s to the Avni demand it was created from, uuid %s, changes %s", demandResponse.get("DemandId"), avniUuid, changes));
            avniSubjectRepository.patch(avniUuid, link);
            return;
        }
        Subject subject = demand.subjectWithoutObservations();
        demandService.populateObservations(subject, demand);
        avniSubjectRepository.create(subject);
    }

    static boolean isCreatedFromAvni(Map<String, Object> demandResponse) {
        Object value = demandResponse.get(IS_CREATED_FROM_AVNI_FIELD);
        return Boolean.TRUE.equals(value) || "true".equalsIgnoreCase(String.valueOf(value));
    }

    public void processError(String demandUuid) throws Exception {
        HashMap<String, Object> demand = demandService.getDemand(demandUuid);
        if (demand == null) {
            logger.warn(String.format("Demand has been deleted now: %s", demandUuid));
            updateErrorRecordAndSyncStatus(null, false, demandUuid);
            return;
        }
        process(demand, false);
    }

    @Override
    public void processDeletion(String deletedEntity) {
        processDemandDeletion(deletedEntity);
    }

    private void processDemandDeletion(String deletedEntity) {
        try {
            logger.info(String.format("Processing demand deletion: externalId %s", deletedEntity));
            avniSubjectRepository.delete(deletedEntity);
        } catch (HttpClientErrorException.NotFound e) {
            logger.error(String.format("Failed to delete non-existent demand: externalId %s", deletedEntity));
        } catch (Exception e) {
            logger.error(String.format("Failed to delete demand: externalId %s", deletedEntity));
        }
    }
}
