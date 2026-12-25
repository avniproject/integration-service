package org.avni_integration_service.tanuh.job;

import com.bugsnag.Bugsnag;
import org.apache.log4j.Logger;
import org.avni_integration_service.avni.client.AvniHttpClient;
import org.avni_integration_service.integration_data.context.IntegrationContext;
import org.avni_integration_service.tanuh.config.TanuhAvniSessionFactory;
import org.avni_integration_service.tanuh.config.TanuhConceptsLoader;
import org.avni_integration_service.tanuh.config.TanuhConfig;
import org.avni_integration_service.tanuh.config.TanuhContextProvider;
import org.avni_integration_service.tanuh.worker.BreastCancerScreeningWorker;
import org.avni_integration_service.tanuh.worker.DiabetesScreeningWorker;
import org.avni_integration_service.tanuh.worker.OralScreeningWorker;
import org.avni_integration_service.util.HealthCheckService;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;

import static java.lang.String.format;

@Component
public class AvniTanuhMainJob {
    private static final Logger logger = Logger.getLogger(AvniTanuhMainJob.class);

    private final Bugsnag bugsnag;
    private final HealthCheckService healthCheckService;
    private final TanuhAvniSessionFactory tanuhAvniSessionFactory;
    private final AvniHttpClient avniHttpClient;
    private final TanuhContextProvider tanuhContextProvider;
    private final OralScreeningWorker oralScreeningWorker;
    private final BreastCancerScreeningWorker breastCancerScreeningWorker;
    private final DiabetesScreeningWorker diabetesScreeningWorker;
    private final TanuhConceptsLoader tanuhConceptsLoader;
    private final TanuhRunFailures tanuhRunFailures;

    public AvniTanuhMainJob(Bugsnag bugsnag, HealthCheckService healthCheckService,
                            TanuhAvniSessionFactory tanuhAvniSessionFactory, AvniHttpClient avniHttpClient,
                            TanuhContextProvider tanuhContextProvider, OralScreeningWorker oralScreeningWorker,
                            BreastCancerScreeningWorker breastCancerScreeningWorker, DiabetesScreeningWorker diabetesScreeningWorker,
                            TanuhConceptsLoader tanuhConceptsLoader, TanuhRunFailures tanuhRunFailures) {
        this.bugsnag = bugsnag;
        this.healthCheckService = healthCheckService;
        this.tanuhAvniSessionFactory = tanuhAvniSessionFactory;
        this.avniHttpClient = avniHttpClient;
        this.tanuhContextProvider = tanuhContextProvider;
        this.oralScreeningWorker = oralScreeningWorker;
        this.breastCancerScreeningWorker = breastCancerScreeningWorker;
        this.diabetesScreeningWorker = diabetesScreeningWorker;
        this.tanuhConceptsLoader = tanuhConceptsLoader;
        this.tanuhRunFailures = tanuhRunFailures;
    }

    public void execute(TanuhConfig tanuhConfig) {
        String name = tanuhConfig.getIntegrationSystem().getName();
        try {
            logger.info(format("Tanuh Main Job Started: %s, as %s", name, tanuhConfig.getAvniImplUser()));
            tanuhContextProvider.set(tanuhConfig);
            avniHttpClient.setAvniSession(tanuhAvniSessionFactory.createSession());
            IntegrationContext.set(tanuhConfig.getIntegrationSystem());
            tanuhContextProvider.setConcepts(tanuhConceptsLoader.load(tanuhConfig.getIntegrationSystem()));
            // The passes share nothing, so a failure in one, such as a missing or future read position, does not keep
            // the others from running. The run still fails, with the first failure reported and the rest attached.
            Exception failure = null;
            try {
                oralScreeningWorker.processNew();
            } catch (Exception e) {
                failure = e;
            }
            try {
                breastCancerScreeningWorker.processNew();
            } catch (Exception e) {
                if (failure == null) failure = e;
                else failure.addSuppressed(e);
            }
            try {
                diabetesScreeningWorker.processNew();
            } catch (Exception e) {
                if (failure == null) failure = e;
                else failure.addSuppressed(e);
            }
            if (failure != null) throw failure;
            tanuhRunFailures.clear(tanuhConfig.getMainJobHealthCheckSlug());
            healthCheckService.success(tanuhConfig.getMainJobHealthCheckSlug());
            logger.info(format("Tanuh Main Job Ended: %s", name));
        } catch (Exception e) {
            healthCheckService.failure(tanuhConfig.getMainJobHealthCheckSlug());
            Optional<Instant> reportedAt = tanuhRunFailures.reportedInFullAt(tanuhConfig.getMainJobHealthCheckSlug(), e);
            if (reportedAt.isPresent()) {
                logger.error(format("Tanuh Main Job Errored: %s, the same failure it reported in full at %s: %s",
                        name, reportedAt.get(), TanuhRunFailures.abbreviate(TanuhRunFailures.describe(e))));
            } else {
                logger.error(format("Tanuh Main Job Errored: %s", name), e);
                bugsnag.notify(e);
            }
        } finally {
            AvniHttpClient.removeAvniSession();
            TanuhContextProvider.clear();
            IntegrationContext.removeContext();
        }
    }
}
