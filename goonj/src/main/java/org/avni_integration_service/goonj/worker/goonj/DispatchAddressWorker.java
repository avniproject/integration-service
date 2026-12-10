package org.avni_integration_service.goonj.worker.goonj;

import org.avni_integration_service.goonj.repository.GoonjBaseRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class DispatchAddressWorker extends BaseGoonjWorker {
    @Autowired
    public DispatchAddressWorker(@Qualifier("DispatchAddressRepository") GoonjBaseRepository crudRepository,
                                 DispatchAddressEventWorker dispatchAddressEventWorker) {
        super(crudRepository, dispatchAddressEventWorker);
    }

    @Override
    public void process(Map<String, Object> filters, boolean updateSyncStatus) throws Exception {
        HashMap<String, Object>[] dispatchAddresses = fetchEvents(filters);
        for (Map<String, Object> dispatchAddress : dispatchAddresses) {
            eventWorker.process(dispatchAddress, updateSyncStatus);
        }
    }

    @Override
    public void processDeletions(Map<String, Object> filters) {
        List<String> deletedDispatchAddresses = fetchDeletionEvents(filters);
        for (String deletedDispatchAddress : deletedDispatchAddresses) {
            eventWorker.processDeletion(deletedDispatchAddress);
        }
    }
}
