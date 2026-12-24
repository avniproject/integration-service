package org.avni_integration_service.goonj.service;

import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.goonj.config.GoonjContextProvider;
import org.avni_integration_service.goonj.domain.DispatchAddress;
import org.avni_integration_service.goonj.repository.DispatchAddressRepository;
import org.avni_integration_service.integration_data.repository.MappingMetaDataRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.HashMap;

import static org.avni_integration_service.goonj.config.GoonjMappingDbConstants.MappingGroup_DispatchAddress;

@Service
public class DispatchAddressService extends BaseGoonjService {
    private final DispatchAddressRepository dispatchAddressRepository;

    @Autowired
    public DispatchAddressService(DispatchAddressRepository dispatchAddressRepository,
                                  MappingMetaDataRepository mappingMetaDataRepository,
                                  GoonjContextProvider goonjContextProvider) {
        super(mappingMetaDataRepository, goonjContextProvider);
        this.dispatchAddressRepository = dispatchAddressRepository;
    }

    public HashMap<String, Object> getDispatchAddress(String addressId) {
        return dispatchAddressRepository.getDispatchAddress(addressId);
    }

    public void populateObservations(Subject subject, DispatchAddress dispatchAddress) {
        populateObservations(subject, dispatchAddress, MappingGroup_DispatchAddress);
    }
}
