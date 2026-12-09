package org.avni_integration_service.goonj.job;

import com.bugsnag.Bugsnag;
import org.avni_integration_service.avni.SyncDirection;
import org.avni_integration_service.avni.client.AvniHttpClient;
import org.avni_integration_service.goonj.config.GoonjAvniSessionFactory;
import org.avni_integration_service.goonj.config.GoonjConfig;
import org.avni_integration_service.goonj.config.GoonjContextProvider;
import org.avni_integration_service.goonj.worker.AvniGoonjErrorRecordsWorker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class AvniGoonjFullErrorJobTest {
    @Mock private AvniGoonjErrorRecordsWorker avniGoonjErrorRecordsWorker;
    @Mock private AvniGoonjErrorRecordsWorker errorRecordsWorker;
    @Mock private Bugsnag bugsnag;
    @Mock private AvniHttpClient avniHttpClient;
    @Mock private GoonjAvniSessionFactory goonjAvniSessionFactory;
    @Mock private GoonjContextProvider goonjContextProvider;
    @Mock private GoonjConfig goonjConfig;

    @InjectMocks
    private AvniGoonjFullErrorJob job;

    @Test
    public void skipsRecordsSwitchedOffByHand() throws Exception {
        job.execute(goonjConfig);

        verify(avniGoonjErrorRecordsWorker).process(SyncDirection.GoonjToAvni, false);
    }
}
