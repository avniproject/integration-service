package org.avni_integration_service.tanuh.job;

import com.bugsnag.Bugsnag;
import org.apache.log4j.Logger;
import org.avni_integration_service.avni.client.AvniHttpClient;
import org.avni_integration_service.integration_data.context.IntegrationContext;
import org.avni_integration_service.tanuh.config.TanuhAvniSessionFactory;
import org.avni_integration_service.tanuh.config.TanuhConceptsLoader;
import org.avni_integration_service.tanuh.config.TanuhConfig;
import org.avni_integration_service.tanuh.config.TanuhContextProvider;
import org.avni_integration_service.tanuh.worker.TanuhScreeningRetryWorker;
import org.avni_integration_service.util.HealthCheckService;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;

import static java.lang.String.format;

@Component
public class AvniTanuhErrorJob {
    private static final Logger logger = Logger.getLogger(AvniTanuhErrorJob.class);

    private final Bugsnag bugsnag;
    private final HealthCheckService healthCheckService;
    private final TanuhAvniSessionFactory tanuhAvniSessionFactory;
    private final AvniHttpClient avniHttpClient;
    private final TanuhContextProvider tanuhContextProvider;
    private final TanuhScreeningRetryWorker tanuhScreeningRetryWorker;
    private final TanuhConceptsLoader tanuhConceptsLoader;
    private final TanuhRunFailures tanuhRunFailures;

    public AvniTanuhErrorJob(Bugsnag bugsnag, HealthCheckService healthCheckService,
                             TanuhAvniSessionFactory tanuhAvniSessionFactory, AvniHttpClient avniHttpClient,
                             TanuhContextProvider tanuhContextProvider, TanuhScreeningRetryWorker tanuhScreeningRetryWorker,
                             TanuhConceptsLoader tanuhConceptsLoader,
                             TanuhRunFailures tanuhRunFailures) {
        this.bugsnag = bugsnag;
        this.healthCheckService = healthCheckService;
        this.tanuhAvniSessionFactory = tanuhAvniSessionFactory;
        this.avniHttpClient = avniHttpClient;
        this.tanuhContextProvider = tanuhContextProvider;
        this.tanuhScreeningRetryWorker = tanuhScreeningRetryWorker;
        this.tanuhConceptsLoader = tanuhConceptsLoader;
        this.tanuhRunFailures = tanuhRunFailures;
    }

    public void execute(TanuhConfig tanuhConfig) {
        String name = tanuhConfig.getIntegrationSystem().getName();
        try {
            logger.info(format("Tanuh Error Job Started: %s, as %s", name, tanuhConfig.getAvniImplUser()));
            tanuhContextProvider.set(tanuhConfig);
            avniHttpClient.setAvniSession(tanuhAvniSessionFactory.createSession());
            IntegrationContext.set(tanuhConfig.getIntegrationSystem());
            tanuhContextProvider.setConcepts(tanuhConceptsLoader.load(tanuhConfig.getIntegrationSystem()));
            boolean allRetried = tanuhScreeningRetryWorker.processWaiting();
            tanuhRunFailures.clear(tanuhConfig.getErrorJobHealthCheckSlug());
            if (allRetried) {
                healthCheckService.success(tanuhConfig.getErrorJobHealthCheckSlug());
                logger.info(format("Tanuh Error Job Ended: %s", name));
            } else {
                healthCheckService.failure(tanuhConfig.getErrorJobHealthCheckSlug());
                logger.warn(format("Tanuh Error Job Ended: %s, with screenings still waiting after a failed retry", name));
            }
        } catch (Exception e) {
            healthCheckService.failure(tanuhConfig.getErrorJobHealthCheckSlug());
            Optional<Instant> reportedAt = tanuhRunFailures.reportedInFullAt(tanuhConfig.getErrorJobHealthCheckSlug(), e);
            if (reportedAt.isPresent()) {
                logger.error(format("Tanuh Error Job Errored: %s, the same failure it reported in full at %s: %s",
                        name, reportedAt.get(), TanuhRunFailures.abbreviate(TanuhRunFailures.describe(e))));
            } else {
                logger.error(format("Tanuh Error Job Errored: %s", name), e);
                bugsnag.notify(e);
            }
        } finally {
            AvniHttpClient.removeAvniSession();
            TanuhContextProvider.clear();
            IntegrationContext.removeContext();
        }
    }
}
