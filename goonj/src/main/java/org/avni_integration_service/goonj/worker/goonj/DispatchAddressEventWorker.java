package org.avni_integration_service.goonj.worker.goonj;

import org.apache.log4j.Logger;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.avni.repository.AvniSubjectRepository;
import org.avni_integration_service.avni.worker.ErrorRecordWorker;
import org.avni_integration_service.goonj.GoonjEntityType;
import org.avni_integration_service.goonj.GoonjErrorType;
import org.avni_integration_service.goonj.config.GoonjContextProvider;
import org.avni_integration_service.goonj.domain.DispatchAddress;
import org.avni_integration_service.goonj.service.AvniGoonjErrorService;
import org.avni_integration_service.goonj.service.DispatchAddressService;
import org.avni_integration_service.integration_data.repository.IntegratingEntityStatusRepository;
import org.avni_integration_service.integration_data.service.error.ErrorClassifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;

import java.util.HashMap;
import java.util.Map;

import static org.avni_integration_service.goonj.domain.DispatchAddress.AddressIdField;

/* The bookmark moves on each record's "LastUpdatedDateTime", which GoonjEventWorker already reads */
@Component
public class DispatchAddressEventWorker extends GoonjEventWorker implements ErrorRecordWorker {
    private static final Logger logger = Logger.getLogger(DispatchAddressEventWorker.class);
    private final DispatchAddressService dispatchAddressService;
    private final AvniSubjectRepository avniSubjectRepository;

    @Autowired
    public DispatchAddressEventWorker(DispatchAddressService dispatchAddressService, AvniGoonjErrorService avniGoonjErrorService,
                                      AvniSubjectRepository avniSubjectRepository, IntegratingEntityStatusRepository integratingEntityStatusRepository,
                                      ErrorClassifier errorClassifier, GoonjContextProvider goonjContextProvider) {
        super(avniGoonjErrorService, integratingEntityStatusRepository, GoonjEntityType.DispatchAddress, errorClassifier, goonjContextProvider);
        this.dispatchAddressService = dispatchAddressService;
        this.avniSubjectRepository = avniSubjectRepository;
    }

    @Override
    public void process(Map<String, Object> event, boolean updateSyncStatus) throws Exception {
        try {
            processDispatchAddress(event);
            updateErrorRecordAndSyncStatus(event, updateSyncStatus, (String) event.get(AddressIdField));
        } catch (Exception e) {
            handleError(event, e, AddressIdField, GoonjErrorType.DispatchAddressAttributesMismatch, updateSyncStatus);
        }
    }

    private void processDispatchAddress(Map<String, Object> dispatchAddressResponse) {
        logger.debug(String.format("Processing dispatch address: name %s || id %s", dispatchAddressResponse.get("AddressName"), dispatchAddressResponse.get(AddressIdField)));
        DispatchAddress dispatchAddress = DispatchAddress.from(dispatchAddressResponse);
        Subject subject = dispatchAddress.subjectWithoutObservations();
        dispatchAddressService.populateObservations(subject, dispatchAddress);
        avniSubjectRepository.create(subject);
    }

    public void processError(String addressId) throws Exception {
        HashMap<String, Object> dispatchAddress = dispatchAddressService.getDispatchAddress(addressId);
        if (dispatchAddress == null) {
            logger.warn(String.format("Dispatch address has been deleted now: %s", addressId));
            updateErrorRecordAndSyncStatus(null, false, addressId);
            return;
        }
        process(dispatchAddress, false);
    }

    @Override
    public void processDeletion(String deletedEntity) {
        try {
            logger.info(String.format("Processing dispatch address deletion: externalId %s", deletedEntity));
            avniSubjectRepository.delete(deletedEntity);
        } catch (HttpClientErrorException.NotFound e) {
            logger.error(String.format("Failed to delete non-existent dispatch address: externalId %s", deletedEntity));
        } catch (Exception e) {
            logger.error(String.format("Failed to delete dispatch address: externalId %s", deletedEntity));
            throw e;
        }
    }
}
