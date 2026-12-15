package org.avni_integration_service.goonj.worker.avni;

import org.apache.log4j.Logger;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.avni.domain.SubjectsResponse;
import org.avni_integration_service.avni.repository.AvniIgnoredConceptsRepository;
import org.avni_integration_service.avni.repository.AvniSubjectRepository;
import org.avni_integration_service.avni.worker.ErrorRecordWorker;
import org.avni_integration_service.goonj.GoonjEntityType;
import org.avni_integration_service.goonj.GoonjErrorType;
import org.avni_integration_service.goonj.config.GoonjContextProvider;
import org.avni_integration_service.goonj.exceptions.GoonjAvniRestException;
import org.avni_integration_service.goonj.repository.GoonjBaseRepository;
import org.avni_integration_service.goonj.service.AvniGoonjErrorService;
import org.avni_integration_service.goonj.util.DateTimeUtil;
import org.avni_integration_service.integration_data.domain.AvniEntityType;
import org.avni_integration_service.integration_data.domain.IntegratingEntityStatus;
import org.avni_integration_service.integration_data.domain.error.ErrorType;
import org.avni_integration_service.integration_data.repository.IntegratingEntityStatusRepository;
import org.avni_integration_service.integration_data.service.error.ErrorClassifier;
import org.springframework.lang.NonNull;
import org.springframework.util.StringUtils;

import java.util.*;

import static org.avni_integration_service.goonj.config.GoonjConstants.*;

public abstract class SubjectWorker implements ErrorRecordWorker {
    private static final int INT_CONSTANT_ONE = 1;
    private final AvniSubjectRepository avniSubjectRepository;
    private final AvniIgnoredConceptsRepository avniIgnoredConceptsRepository;
    private final AvniGoonjErrorService avniGoonjErrorService;
    private final IntegratingEntityStatusRepository integrationEntityStatusRepository;

    private final GoonjErrorType goonjErrorType;
    private final GoonjEntityType entityType;
    private final String subjectType;
    private final String avniSubjectType;
    private final Logger logger;
    private final ErrorClassifier errorClassifier;
    private final GoonjContextProvider goonjContextProvider;

    public SubjectWorker(AvniSubjectRepository avniSubjectRepository,
                         AvniIgnoredConceptsRepository avniIgnoredConceptsRepository,
                         AvniGoonjErrorService avniGoonjErrorService,
                         IntegratingEntityStatusRepository integrationEntityStatusRepository,
                         GoonjErrorType goonjErrorType, GoonjEntityType entityType, Logger logger,
                         ErrorClassifier errorClassifier,
                         GoonjContextProvider goonjContextProvider) {
        this(avniSubjectRepository, avniIgnoredConceptsRepository, avniGoonjErrorService, integrationEntityStatusRepository,
                goonjErrorType, entityType, entityType.getDbName(), logger, errorClassifier, goonjContextProvider);
    }

    /**
     * For a push whose sync bookmark is named differently from the Avni subject type it reads,
     * e.g. the Demand push keeps its own "Avni Demand" bookmark, separate from the Demand pull's
     */
    public SubjectWorker(AvniSubjectRepository avniSubjectRepository,
                         AvniIgnoredConceptsRepository avniIgnoredConceptsRepository,
                         AvniGoonjErrorService avniGoonjErrorService,
                         IntegratingEntityStatusRepository integrationEntityStatusRepository,
                         GoonjErrorType goonjErrorType, GoonjEntityType entityType, String avniSubjectType, Logger logger,
                         ErrorClassifier errorClassifier,
                         GoonjContextProvider goonjContextProvider) {
        this.avniSubjectRepository = avniSubjectRepository;
        this.avniIgnoredConceptsRepository = avniIgnoredConceptsRepository;
        this.avniGoonjErrorService = avniGoonjErrorService;
        this.integrationEntityStatusRepository = integrationEntityStatusRepository;
        this.goonjErrorType = goonjErrorType;
        this.entityType = entityType;
        this.subjectType = entityType.getDbName();
        this.avniSubjectType = avniSubjectType;
        this.logger = logger;
        this.errorClassifier = errorClassifier;
        this.goonjContextProvider = goonjContextProvider;
    }

    public void processSubjects() throws Exception {
        processSubjects(Collections.emptyMap(), UPDATE_SYNC_STATUS_GOONJ_MAIN_JOB);
    }

    public void processSubjects(@NonNull Map<String, Object> filters, boolean updateSyncStatus) throws Exception {
        IntegratingEntityStatus status = integrationEntityStatusRepository.findByEntityType(subjectType);
        Date cutoffDateTime = getEffectiveCutoffDateTime(status);
        Object taskDateTimeFilter = filters.getOrDefault(FILTER_KEY_TIMESTAMP, cutoffDateTime);
        Map<String, Object> conceptsFilterValue = (Map<String, Object>) filters.getOrDefault(FILTER_KEY_CONCEPTS, Collections.emptyMap());
        String locationIdsFilterValue = (String) filters.getOrDefault(FILTER_KEY_LOCATION_IDS, EMPTY_STRING);
        Date readUptoDateTime = Objects.nonNull(taskDateTimeFilter) && (taskDateTimeFilter instanceof String)
                ? DateTimeUtil.convertToDate((String) taskDateTimeFilter) : cutoffDateTime; //Use db CutOffDateTime
        while (true) {
            SubjectsResponse response;
            if(StringUtils.hasText(locationIdsFilterValue) || (Objects.nonNull(conceptsFilterValue) && !conceptsFilterValue.isEmpty())) {
                response = avniSubjectRepository.getSubjects(readUptoDateTime, avniSubjectType, locationIdsFilterValue, conceptsFilterValue);
            } else {
                response = avniSubjectRepository.getSubjects(readUptoDateTime, avniSubjectType);
            }
            Subject[] subjects = response.getContent();
            int totalPages = response.getTotalPages();
            logger.info(String.format("Found %d subjects that are newer than %s", subjects.length, readUptoDateTime));
            if (subjects.length == 0) break;
            for (Subject subject : subjects) {
                processSubject(subject, updateSyncStatus, goonjErrorType);
                readUptoDateTime = DateTimeUtil.convertToDate(subject.getLastModifiedDateTime().toString());
            }
            if (totalPages == INT_CONSTANT_ONE) {
                logger.info("Finished processing all pages");
                break;
            }
        }
    }

    /**
     *
     * @param status
     * @return EffectiveCutoffDateTime
     */
    private Date getEffectiveCutoffDateTime(IntegratingEntityStatus status) {
        return status.getReadUptoDateTime();
    }

    @Override
    public void processError(String entityUuid) throws Exception {
        Subject subject = avniSubjectRepository.getSubject(entityUuid);
        if (subject == null) {
            String message = String.format("Subject has been deleted now: %s", entityUuid);
            logger.warn(message);
            avniGoonjErrorService.errorOccurred(entityUuid, GoonjErrorType.EntityIsDeleted.name(), AvniEntityType.Subject, message,null);
            return;
        }

        processSubject(subject, false, goonjErrorType);
    }

    public void processSubject(Subject subject, boolean updateSyncStatus, GoonjErrorType goonjErrorType) throws Exception {
        removeIgnoredObservations(subject);
        logger.debug(String.format("Processing avni subject %s", subject.getUuid()));

        if (shouldFilterSubject(subject)) {
            logger.warn(String.format("Subject should be filtered out: %s", subject.getUuid()));
            updateErrorRecordAndSyncStatus(subject, updateSyncStatus, subject.getUuid());
            return;
        }

        try {
            createSubject(subject);
            updateErrorRecordAndSyncStatus(subject, updateSyncStatus, subject.getUuid());
        }catch (GoonjAvniRestException exception){
            handleError(subject, exception, updateSyncStatus, goonjErrorType,exception.getErrorBody());
        }
        catch (Exception e) {
            handleError(subject, e, updateSyncStatus, goonjErrorType,null);
        }
    }

    protected void handleError(Subject subject, Exception exception,
                               boolean updateSyncStatus, GoonjErrorType goonjErrorType,Map<String,Object> errorBody) throws Exception {
        logger.error(String.format("Avni subject %s could not be synced to Goonj Salesforce. ", subject.getUuid()), exception);
        ErrorType classifiedErrorType = errorClassifier.classify(goonjContextProvider.get().getIntegrationSystem(),
                exception, goonjContextProvider.get().getBypassErrors(), GoonjErrorType.UnclassifiedError.name());
        if (classifiedErrorType == null) {
            throw exception;
        }
        createOrUpdateErrorRecordAndSyncStatus(subject, updateSyncStatus, subject.getUuid(),
                classifiedErrorType.getName(), exception.getLocalizedMessage(),errorBody);
    }

    protected abstract void createSubject(Subject subject);

    protected void syncSubjectToGoonj(Subject subject, GoonjBaseRepository repository, String subjectTypeId) {
        HashMap<String, Object>[] response = repository.createEvent(subject);
        logger.debug(String.format("%s %s synced successfully. ", subjectTypeId, response[0].get(subjectTypeId)));
    }

    private void removeIgnoredObservations(Subject subject) {
        var observations = subject.getObservations();
        avniIgnoredConceptsRepository.getIgnoredConcepts().forEach(observations::remove);
        subject.setObservations(observations);
    }

    private boolean shouldFilterSubject(Subject subject) {
        return !subject.isCompleted() || subject.getVoided() || shouldSkip(subject);
    }

    /**
     * Subjects of this type that must not be sent to Salesforce, over and above incomplete and voided ones
     */
    protected boolean shouldSkip(Subject subject) {
        return false;
    }

    private void updateErrorRecordAndSyncStatus(Subject subject, boolean updateSyncStatus, String sid) {
        avniGoonjErrorService.successfullyProcessed(sid, entityType);
        updateSyncStatus(subject, updateSyncStatus);
    }

    private void createOrUpdateErrorRecordAndSyncStatus(Subject subject, boolean updateSyncStatus, String sid, String goonjErrorTypeName, String errorMsg,Map<String,Object> errorBody) {
        subject.getAddress();
        avniGoonjErrorService.errorOccurred(sid, goonjErrorTypeName, entityType, errorMsg, errorBody);
        updateSyncStatus(subject, updateSyncStatus);
    }

    private void updateSyncStatus(Subject subject, boolean updateSyncStatus) {
        if (updateSyncStatus) {
            updateReadUptoDateTime(subject);
        }
    }

    private void updateReadUptoDateTime(Subject subject) {
        IntegratingEntityStatus intEnt = integrationEntityStatusRepository.findByEntityType(subjectType);
        intEnt.setReadUptoDateTime(DateTimeUtil.convertToDate(subject.getLastModifiedDateTime().toString()));
        integrationEntityStatusRepository.save(intEnt);
    }

    public void performAllProcesses() throws Exception {
        processSubjects();
    }

    /**
     * To be invoked by GoonjAdhocTask Jobs only
     * @param filters
     *       {
     *          "dateTimestamp": "2024-10-10 12:34:56.123456Z",
     *          "locationIds": "1234,2345",
     *          "concepts": "{"Account name": "Goonj Karnataka"}"
     *       }
     * @throws Exception
     */
    public void performAllProcesses(Map<String, Object> filters) throws Exception {
        processSubjects(filters, UPDATE_SYNC_STATUS_GOONJ_ADHOC_JOB);
    }
}
