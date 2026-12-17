package org.avni_integration_service.tanuh.worker;

import org.apache.log4j.Logger;
import org.avni_integration_service.avni.domain.GeneralEncounter;
import org.avni_integration_service.avni.domain.Subject;
import org.avni_integration_service.avni.repository.AvniEncounterRepository;
import org.avni_integration_service.avni.repository.AvniSubjectRepository;
import org.avni_integration_service.integration_data.domain.AvniEntityType;
import org.avni_integration_service.integration_data.repository.ErrorRecordRepository;
import org.avni_integration_service.integration_data.repository.IntegratingEntityStatusRepository;
import org.avni_integration_service.tanuh.config.TanuhConfig;
import org.avni_integration_service.tanuh.config.TanuhContextProvider;
import org.avni_integration_service.tanuh.domain.OralScreeningInputs;
import org.avni_integration_service.tanuh.domain.PhotoAddresses;
import org.avni_integration_service.tanuh.domain.TanuhConcepts;
import org.avni_integration_service.tanuh.domain.TanuhConcepts.Concept;
import org.avni_integration_service.tanuh.dqs.DqsClient;
import org.avni_integration_service.tanuh.dqs.DqsException;
import org.avni_integration_service.tanuh.dqs.DqsResult;
import org.avni_integration_service.tanuh.dqs.OralScreeningRecord;
import org.avni_integration_service.tanuh.dqs.RegistrationRecord;
import org.avni_integration_service.tanuh.model.HighRiskModelClient;
import org.avni_integration_service.tanuh.model.HighRiskModelException;
import org.avni_integration_service.tanuh.model.S3Uris;
import org.avni_integration_service.tanuh.model.Submission;
import org.avni_integration_service.tanuh.service.PhotoOutsideStorageException;
import org.avni_integration_service.tanuh.service.SentScreenings;
import org.avni_integration_service.tanuh.service.TanuhAlerts;
import org.avni_integration_service.tanuh.service.TanuhErrorService;
import org.avni_integration_service.tanuh.service.TanuhPhotoDownloader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

// Each new or edited Oral Screening goes to the data quality service, and the QC verdict is written back to it. The
// screening is then handed to Tanuh's high-risk model service, which works on its own time and writes its result to Avni
// itself. A QC Fail does not hold it back, as Tanuh made the check information only (Fathima for Tanuh, 15 Dec 2026,
// PE-375), unless qc_blocks_model says true, when only a screening that passed QC goes. Nor, with that setting not true,
// does the data quality service being down: the screening goes with no verdict, and the retry job writes the verdict it
// owes (owesQualityCheck). A photo problem holds it back whatever the setting: no photo the model can read, a photo not
// yet uploaded, or one Avni will not sign. The job writes whether the call was made, in OCSHR Call Made. With the data
// quality check switched off (dqs_enabled false), every screening with a photo the model can read is handed over, and
// OCSHR Call Made is all the job writes.
@Component
public class OralScreeningWorker {
    public static final String CURSOR_ENTITY_TYPE = "TanuhOralScreening";
    static final int PAGE_SIZE = EncounterCursorWalker.PAGE_SIZE;
    // Tanuh's service takes 1 to 13 photos per case (its intake guide, section 8).
    static final int MAX_IMAGES = 13;
    private static final Logger logger = Logger.getLogger(OralScreeningWorker.class);
    private static final String WHAT = "Screening";

    private final AvniEncounterRepository avniEncounterRepository;
    private final AvniSubjectRepository avniSubjectRepository;
    private final DqsClient dqsClient;
    private final TanuhPhotoDownloader tanuhPhotoDownloader;
    private final HighRiskModelClient highRiskModelClient;
    private final TanuhErrorService tanuhErrorService;
    private final TanuhAlerts tanuhAlerts;
    private final SentScreenings sentScreenings;
    private final ErrorRecordRepository errorRecordRepository;
    private final TanuhContextProvider tanuhContextProvider;
    private final Clock clock;
    private final EncounterCursorWalker walker;

    @Autowired
    public OralScreeningWorker(AvniEncounterRepository avniEncounterRepository, AvniSubjectRepository avniSubjectRepository,
                               DqsClient dqsClient, TanuhPhotoDownloader tanuhPhotoDownloader,
                               HighRiskModelClient highRiskModelClient, TanuhErrorService tanuhErrorService,
                               TanuhAlerts tanuhAlerts, SentScreenings sentScreenings, ErrorRecordRepository errorRecordRepository,
                               IntegratingEntityStatusRepository integratingEntityStatusRepository,
                               TanuhContextProvider tanuhContextProvider) {
        this(avniEncounterRepository, avniSubjectRepository, dqsClient, tanuhPhotoDownloader, highRiskModelClient,
                tanuhErrorService, tanuhAlerts, sentScreenings, errorRecordRepository, integratingEntityStatusRepository, tanuhContextProvider,
                Clock.systemUTC(), PAGE_SIZE);
    }

    OralScreeningWorker(AvniEncounterRepository avniEncounterRepository, AvniSubjectRepository avniSubjectRepository,
                        DqsClient dqsClient, TanuhPhotoDownloader tanuhPhotoDownloader,
                        HighRiskModelClient highRiskModelClient, TanuhErrorService tanuhErrorService,
                        TanuhAlerts tanuhAlerts, SentScreenings sentScreenings, ErrorRecordRepository errorRecordRepository,
                        IntegratingEntityStatusRepository integratingEntityStatusRepository,
                        TanuhContextProvider tanuhContextProvider, Clock clock, int pageSize) {
        this.avniEncounterRepository = avniEncounterRepository;
        this.avniSubjectRepository = avniSubjectRepository;
        this.dqsClient = dqsClient;
        this.tanuhPhotoDownloader = tanuhPhotoDownloader;
        this.highRiskModelClient = highRiskModelClient;
        this.tanuhErrorService = tanuhErrorService;
        this.tanuhAlerts = tanuhAlerts;
        this.sentScreenings = sentScreenings;
        this.errorRecordRepository = errorRecordRepository;
        this.tanuhContextProvider = tanuhContextProvider;
        this.clock = clock;
        this.walker = new EncounterCursorWalker(avniEncounterRepository, integratingEntityStatusRepository, pageSize);
    }

    // Oldest first from the organisation's cursor; a version handled in an earlier run meets the eligibility checks.
    public void processNew() {
        String oralScreening = tanuhContextProvider.getConcepts().name(Concept.ORAL_SCREENING);
        walker.walk(CURSOR_ENTITY_TYPE, oralScreening, screening -> processScreening(screening, true));
    }

    // checkOpenErrorRecord is false only for the retry job (#132), which owns the screenings that have one.
    public ScreeningOutcome processScreening(GeneralEncounter s, boolean checkOpenErrorRecord) {
        String uuid = s.getUuid();
        boolean handOverCutShort;
        try {
            TanuhConfig config = tanuhContextProvider.get();
            TanuhConcepts concepts = tanuhContextProvider.getConcepts();
            if (!concepts.name(Concept.ORAL_SCREENING).equals(s.getEncounterType()) || !s.isCompleted() || Boolean.TRUE.equals(s.getVoided()))
                return skipped(uuid, "not a completed, live Oral Screening");
            // A version the job or Tanuh's service wrote has been checked, so it is left alone, unless it still waits to
            // be handed over with OCSHR Call Made empty (awaitsHandOver). Then its hand-over was cut short: the job stopped
            // before writing Call Made, or Tanuh's result landed after a send that timed out. It is handed over without a
            // second check. While qc_blocks_model is not true, a screening is sent when the data quality service is down
            // (Fathima for Tanuh, 15 Dec 2026, PE-375), and then owes its check (owesQualityCheck). The main job leaves
            // that check to the retry job, which checks it whoever wrote it last, as Tanuh's result usually lands first
            // (Adam, 15 Dec 2026, PE-375). One that owes its check, with OCSHR Call Made empty and no send in the job's
            // record, was never handed over: the job stopped after removing the verdict an edit carried and before the
            // send. The main job checks it in full, as it does a person's version (Adam, 16 Dec 2026, PE-375). One with
            // an open error record still waits for the retry job.
            handOverCutShort = lastChangedByJobOrModel(s, config)
                    && !(owesQualityCheck(s) && (!checkOpenErrorRecord || neverHandedOver(s, concepts)));
            if (handOverCutShort && !awaitsHandOver(s, concepts))
                return skipped(uuid, "last changed by the job or the high-risk model service");
            if (checkOpenErrorRecord && errorRecordRepository.findByAvniEntityTypeAndEntityId(AvniEntityType.GeneralEncounter, uuid) != null)
                return skipped(uuid, "waiting for a retry");
            // The listed copy is sent only if it is still the screening as it is now: a page can take minutes, and a
            // worker's edit since, or the retry job finishing the same hand-over, would otherwise send a stale copy.
            if (handOverCutShort && changedSince(uuid, s.getLastModifiedDate())) return changed(uuid);
        } catch (Exception e) {
            return failed(uuid, TanuhErrorService.SCREENING_PROCESSING_FAILED, e);
        }
        return handOverCutShort ? handOver(s, null) : check(s);
    }

    // The data quality check and the QC verdict, then the hand-over of a screening that may go and can be sent. With the
    // check off (dqs_enabled false, Adam, 17 Nov 2026), the data quality service is not asked, no verdict is written,
    // and every screening with a photo Tanuh's model can read is handed over; the job writes only OCSHR Call Made. While
    // qc_blocks_model is not true, the data quality service being down does not hold the screening back either (Fathima
    // for Tanuh, 15 Dec 2026, PE-375): no verdict is written, and the outage is recorded after the hand-over, so the retry
    // job writes the verdict the screening owes (owesQualityCheck).
    private ScreeningOutcome check(GeneralEncounter s) {
        String uuid = s.getUuid();
        Date listedAt = s.getLastModifiedDate();
        boolean send;
        boolean wrote;
        DqsException outage = null;
        try {
            TanuhConfig config = tanuhContextProvider.get();
            TanuhConcepts concepts = tanuhContextProvider.getConcepts();
            Subject patient = avniSubjectRepository.getSubjectOrThrow(s.getSubjectId());
            if (Boolean.TRUE.equals(patient.getVoided()))
                return skipped(uuid, "patient deleted");

            boolean checkOn = config.isDataQualityCheckOn();
            OptionalInt notUploaded = PhotoAddresses.firstNotUploaded(OralScreeningInputs.from(s, concepts).getPhotoUrls());
            if (notUploaded.isPresent()) return photoNotUploaded(uuid, notUploaded.getAsInt(), checkOn, listedAt, concepts);
            boolean photoOutsideStorage = false;
            boolean passed = true;
            if (checkOn) {
                try {
                    // The registration goes first, so the rules that compare the screening with the patient find it. It is
                    // sent with every screening: the service keeps one registration per patient, replaced on each send, and
                    // an edited patient is carried by the next screening. Neither payload is logged: they carry the patient's
                    // details and, in the screening's, links to the photos. Those links last two minutes, so the client
                    // signs them just before each post.
                    dqsClient.submit(DqsClient.REGISTRATION, RegistrationRecord.from(s, patient, concepts));
                    // A photo Avni will not sign (a 403) is outside the organisation's media storage. The service is not
                    // asked, and the screening fails QC and is marked not sent in one write (Adam, 17 Nov 2026), whatever
                    // qc_blocks_model says: photoOutsideStorage holds it back where a QC Fail alone would not.
                    try {
                        DqsResult quality = dqsClient.submit(DqsClient.ORAL_SCREENING, () -> OralScreeningRecord.from(s, patient, concepts, tanuhPhotoDownloader::sign));
                        DqsResult.QcVerdict qc = quality.verdict(config.getQcFailRules());
                        QcVerdicts.log(logger, WHAT, uuid, quality, qc, "qc_fail_rules");
                        passed = qc.passed();
                    } catch (PhotoOutsideStorageException e) {
                        logger.warn(String.format("Screening %s has a photo Avni will not sign, outside the organisation's media storage: %s and not sent to the high-risk model", uuid, concepts.name(Concept.QC_FAIL)));
                        photoOutsideStorage = true;
                        passed = false;
                    }
                } catch (DqsException e) {
                    // While qc_blocks_model says true, the screening waits for its verdict before it can go, as before.
                    if (config.qcFailBlocksTheModel()) throw e;
                    outage = e;
                }
            }
            boolean checked = checkOn && outage == null;
            // Checked right before the write, so an edit synced while the service answered is not written over.
            if (changedSince(uuid, listedAt)) return changed(uuid);
            // The check time changes on every write (QcVerdicts.values), or the worker would stay the last editor and
            // the screening be sent again on every run.
            // A screening goes to Tanuh's model once at most, and a Yes or No is final, even after an edit (Adam, 17 Nov
            // 2026). The job's own record decides, as a phone's edit can clear OCSHR Call Made on the screening: an
            // answer it holds is written back, and a send whose answer was lost is repeated as it was, whatever the edit.
            // A screening never decided that will not be sent is marked No in the same write: it failed QC while
            // qc_blocks_model says true, has a photo Avni will not sign, or has no photo Tanuh's model can read. Each
            // answer is kept before it is written, so the screening can be put right.
            Optional<SentScreenings.SentScreening> recordedSend = sentScreenings.find(uuid);
            Optional<Concept> recordedAnswer = recordedSend.flatMap(SentScreenings.SentScreening::callMade);
            Object callMadeOnScreen = s.getObservation(concepts.name(Concept.OCSHR_CALL_MADE));
            boolean neverDecided = callMadeOnScreen == null && recordedSend.isEmpty();
            // A send with no answer is settled by an answer a person wrote on the screening, such as one whose send kept
            // failing that they settled with Tanuh (runbook, section 8); otherwise it is repeated as it was.
            Optional<Concept> answerOnScreen = answerOn(callMadeOnScreen, concepts);
            boolean answerLost = recordedSend.isPresent() && recordedAnswer.isEmpty() && answerOnScreen.isEmpty();
            // A QC Fail does not hold a screening back unless qc_blocks_model says true (Fathima for Tanuh, 15 Dec 2026,
            // PE-375); a photo Avni will not sign always does.
            boolean mayGo = passed || (!config.qcFailBlocksTheModel() && !photoOutsideStorage);
            send = answerLost || (mayGo && neverDecided && imageUris(s, concepts).isPresent());
            boolean markedNotSent = neverDecided && !send;
            Map<String, Object> values = checked ? QcVerdicts.values(passed, concepts, clock) : new HashMap<>();
            // A phone's edit can carry the verdict of the version before, which would make the screening look checked,
            // so an outage removes it. Only one it carries: a write that changes nothing leaves the worker as the last
            // editor, and OCSHR Call Made would then not be written after the hand-over.
            String qcStatus = concepts.name(Concept.QC_STATUS);
            String qcCheckTime = concepts.name(Concept.QC_CHECK_TIME);
            if (outage != null && (s.getObservation(qcStatus) != null || s.getObservation(qcCheckTime) != null)) {
                values.put(qcStatus, null);
                values.put(qcCheckTime, null);
            }
            if (markedNotSent) {
                sentScreenings.answer(uuid, Concept.NO);
                if (photoOutsideStorage)
                    tanuhAlerts.screeningNeedsAPerson(uuid, TanuhAlerts.Reason.PHOTO_OUTSIDE_STORAGE,
                            String.format("Avni refused to sign one of its photos for the data quality service, so it is marked %s and %s %s",
                                    concepts.name(Concept.QC_FAIL), concepts.name(Concept.OCSHR_CALL_MADE), concepts.name(Concept.NO)));
                values.put(concepts.name(Concept.OCSHR_CALL_MADE), concepts.name(Concept.NO));
            } else if (recordedSend.isPresent() && recordedAnswer.isEmpty() && answerOnScreen.isPresent()) {
                logger.info(String.format("Screening %s: the %s %s written on it settles the job's record of its send", uuid,
                        concepts.name(Concept.OCSHR_CALL_MADE), callMadeOnScreen));
                sentScreenings.answer(uuid, answerOnScreen.get());
            } else if (callMadeOnScreen == null && recordedAnswer.isPresent()) {
                logger.warn(String.format("Screening %s lost its %s in an edit: %s is written back from the job's record and it is not sent again",
                        uuid, concepts.name(Concept.OCSHR_CALL_MADE), concepts.name(recordedAnswer.get())));
                values.put(concepts.name(Concept.OCSHR_CALL_MADE), concepts.name(recordedAnswer.get()));
            }
            // With no verdict to write, the check off or the service down, there can be nothing to write when the
            // screening is already marked, or is about to be sent.
            wrote = !values.isEmpty();
            String callMade = concepts.name(Concept.OCSHR_CALL_MADE);
            if (wrote) {
                avniEncounterRepository.patch(uuid, values);
                if (checked)
                    logger.info(String.format("Screening %s: %s written", uuid, passed ? concepts.name(Concept.QC_PASS) : concepts.name(Concept.QC_FAIL)));
                else if (outage != null)
                    logger.info(String.format("Screening %s has no verdict, as the data quality service did not give one%s%s", uuid,
                            values.containsKey(qcStatus) ? "; the verdict it carried from the version before is removed" : "",
                            values.containsKey(callMade) ? String.format("; %s %s written", callMade, values.get(callMade)) : ""));
                else
                    logger.info(String.format("Screening %s: %s %s written", uuid, callMade, values.get(callMade)));
            }
            // One held back by its verdict has the rules that failed it logged above.
            if (mayGo && markedNotSent)
                logger.warn(String.format("Screening %s %s but has no photo, or a photo outside S3: marked not sent to the high-risk model", uuid,
                        !checkOn ? "is not checked for quality" : outage != null ? "waits for its quality check" : passed ? "passed QC"
                                : "failed QC, which does not hold it back as qc_blocks_model is not true,"));
        } catch (DqsException e) {
            return failed(uuid, TanuhErrorService.DATA_QUALITY_CALL_FAILED, e);
        } catch (Exception e) {
            return failed(uuid, TanuhErrorService.SCREENING_PROCESSING_FAILED, e);
        }
        // Handed over only once its verdict, if any, is on the screening: the hand-over is the last step, so a failure in
        // it leaves the verdict standing and only the hand-over waits for the retry (handOverAgain). When nothing was
        // written before the hand-over, the check off or the service down, the listed version is what its answer must
        // still find.
        if (outage == null) {
            if (send) return handOver(s, wrote ? null : listedAt);
            return wrote ? ScreeningOutcome.WRITTEN : skipped(uuid, "already marked, and the data quality check is off");
        }
        // The outage is recorded after the hand-over, as every failure is: recorded before, it would let a retry running
        // beside this run take the screening up mid-send and send it a second time. A stop between the two leaves it
        // sent with no verdict and nothing waiting for its check, a gap runbook section 8 names with its remedy.
        if (send) handOver(s, wrote ? null : listedAt);
        return failed(uuid, TanuhErrorService.DATA_QUALITY_CALL_FAILED, outage);
    }

    // A photo whose answer is not an uploaded file's address, such as the bare "<uuid>.jpg" a phone leaves when its upload
    // did not finish. Nothing is sent to the data quality service, the patient's registration included, and nothing to
    // Tanuh's model. With the check on the screening is marked QC Fail, so it stops waiting; OCSHR Call Made is left empty
    // and the job's record of sends untouched, so the edit that brings the photo's address is checked and, if it may go,
    // handed over like any new screening. A person is told which photo, never its address.
    private ScreeningOutcome photoNotUploaded(String uuid, int photo, boolean checkOn, Date listedAt, TanuhConcepts concepts) {
        if (checkOn) {
            // An edit since is read next, and reported then, so a person is told once.
            if (changedSince(uuid, listedAt)) return changed(uuid);
            avniEncounterRepository.patch(uuid, QcVerdicts.values(false, concepts, clock));
        }
        logger.warn(String.format("Screening %s: photo %d is not an uploaded file's address; %snot sent to the data quality service or the high-risk model until an edit brings it",
                uuid, photo, checkOn ? concepts.name(Concept.QC_FAIL) + " written, " : ""));
        tanuhAlerts.screeningNeedsAPerson(uuid, TanuhAlerts.Reason.PHOTO_NOT_UPLOADED, String.format("photo %d", photo));
        return checkOn ? ScreeningOutcome.WRITTEN : skipped(uuid, "a photo is not uploaded");
    }

    // The retry of a screening whose verdict was written but whose hand-over failed. The screening is read again for
    // the retry, so one already marked sent or not sent, or no longer waiting to be handed over (awaitsHandOver) with no
    // send of its own to settle, is not handed over.
    public ScreeningOutcome handOverAgain(GeneralEncounter s) {
        TanuhConcepts concepts = tanuhContextProvider.getConcepts();
        if (!awaitsHandOver(s, concepts)) {
            logger.info(String.format("Screening %s has %s set, or was never sent and is held back by its %s or a photo not yet uploaded: not handed over", s.getUuid(),
                    concepts.name(Concept.OCSHR_CALL_MADE), concepts.name(Concept.QC_STATUS)));
            return ScreeningOutcome.SKIPPED;
        }
        return handOver(s, null);
    }

    // The hand-over of a screening just checked, of one whose hand-over was cut short, and of one whose hand-over is
    // retried. OCSHR Call Made says whether the call was made (Adam, 17 Nov 2026): Yes once Tanuh's service answers for
    // the case, whether it took it, refused it, or already holds it with other photos, and No without a call when Avni
    // will not sign one of its photos. A call that fails or gets no answer writes nothing, and the same request goes
    // again. A refusal, a case held with other photos and a photo Avni will not sign are reported. listedAt is the
    // version's time when nothing was written to it before the hand-over, and null otherwise (see writeCallMade).
    private ScreeningOutcome handOver(GeneralEncounter s, Date listedAt) {
        String uuid = s.getUuid();
        try {
            Optional<SentScreenings.SentScreening> recordedSend = sentScreenings.find(uuid);
            Optional<Concept> recordedAnswer = recordedSend.flatMap(SentScreenings.SentScreening::callMade);
            // Settled before: nothing is sent, and the answer an edit cleared is written back.
            if (recordedAnswer.isPresent()) return writeCallMade(uuid, recordedAnswer.get(), listedAt);
            Optional<List<String>> firstSend = recordedSend.flatMap(SentScreenings.SentScreening::imageUris);
            OralScreeningInputs inputs = OralScreeningInputs.from(s, tanuhContextProvider.getConcepts());
            List<String> uris;
            if (firstSend.isPresent()) {
                // A send whose answer was lost: Tanuh may hold it, so it is repeated as it was, whatever an edit changed
                // since, and Tanuh answers the repeat as the same case. An edit's photos never reach the model. The
                // phone's verdict is not recorded, so the repeat carries the answer the screening holds now.
                uris = firstSend.get();
            } else {
                Optional<List<String>> imageUris = inputs.hasPhotos() ? S3Uris.all(inputs.getPhotoUrls()) : Optional.empty();
                // Met only when the hand-over was cut short or is retried: a screening just checked has its No in its verdict.
                if (imageUris.isEmpty()) {
                    logger.warn(String.format("Screening %s has no photo, or a photo outside S3: not sent to the high-risk model", uuid));
                    sentScreenings.answer(uuid, Concept.NO);
                    return writeCallMade(uuid, Concept.NO, listedAt);
                }
                uris = imageUris.get();
                // Sending more would earn a refusal, and a refused case is never scored, so the first ones in the form's
                // order go (Adam, 17 Nov 2026). A case cannot change once sent: should Tanuh raise the limit, these keep the
                // photos they were sent with.
                if (uris.size() > MAX_IMAGES) {
                    logger.warn(String.format("Screening %s has %d photos and Tanuh's service takes at most %d per case: the first %d are sent", uuid, uris.size(), MAX_IMAGES, MAX_IMAGES));
                    uris = List.copyOf(uris.subList(0, MAX_IMAGES));
                }
                OptionalInt refusedPhoto = photoAvniRefuses(inputs.getPhotoUrls());
                if (refusedPhoto.isPresent()) {
                    logger.warn(String.format("Screening %s: Avni will not sign photo %d, which is outside the organisation's media storage: marked not sent to the high-risk model", uuid, refusedPhoto.getAsInt()));
                    sentScreenings.answer(uuid, Concept.NO);
                    tanuhAlerts.screeningNeedsAPerson(uuid, TanuhAlerts.Reason.PHOTO_OUTSIDE_STORAGE,
                            String.format("Avni refused to sign photo %d before the hand-over", refusedPhoto.getAsInt()));
                    return writeCallMade(uuid, Concept.NO, listedAt);
                }
                // Kept before the send, so a send whose answer is lost is repeated with these photos and no others.
                sentScreenings.attempt(uuid, uris);
            }
            Submission submission = highRiskModelClient.submit(uuid, uris, inputs.getEdgeVerdict());
            switch (submission.outcome()) {
                case ACCEPTED -> {
                    sentScreenings.answer(uuid, Concept.YES);
                    return writeCallMade(uuid, Concept.YES, listedAt);
                }
                case REFUSED -> {
                    logger.warn(String.format("Screening %s was refused by the high-risk model service, which will not score it; the call was made, so it is marked sent: %s", uuid, submission.detail()));
                    return sentButNotScored(uuid, TanuhAlerts.Reason.REFUSED, submission.detail(), listedAt);
                }
                case CONFLICT -> {
                    logger.warn(String.format("Screening %s is held by the high-risk model service with other photos, which are the ones it scores; the call was made, so it is marked sent: %s", uuid, submission.detail()));
                    return sentButNotScored(uuid, TanuhAlerts.Reason.HELD_WITH_OTHER_PHOTOS, submission.detail(), listedAt);
                }
                default -> throw new HighRiskModelException("The high-risk model service gave an answer the job does not know: " + submission.outcome());
            }
        } catch (Exception e) {
            // The model client logs nothing when it throws, so this is where the reason is logged and recorded. An
            // answer with no outcome lands here too, as a failed call: nothing is written and the same request goes again.
            return failed(uuid, TanuhErrorService.MODEL_CALL_FAILED, e);
        }
    }

    // Tanuh's service answered for the case without taking these photos, so it will not score them, but the call was
    // made: Yes is kept and written, the screening is never sent again, and a person is told so they can take it up with
    // Tanuh's team. The answer is kept and reported before the write, so a write that does not land loses neither.
    private ScreeningOutcome sentButNotScored(String uuid, TanuhAlerts.Reason reason, String detail, Date listedAt) {
        sentScreenings.answer(uuid, Concept.YES);
        tanuhAlerts.screeningNeedsAPerson(uuid, reason, detail);
        return writeCallMade(uuid, Concept.YES, listedAt);
    }

    // Avni signs only an address in the organisation's own media storage and answers 403 for any other, so another
    // organisation's photo written into this screening's answer is never sent. This gives the first photo it refuses, if
    // any. Any other failure to sign is no verdict on the photo, so it throws and the screening waits. The signed link is
    // not used: nothing is downloaded.
    private OptionalInt photoAvniRefuses(List<String> photoUrls) throws HighRiskModelException {
        for (int i = 0; i < photoUrls.size(); i++) {
            try {
                tanuhPhotoDownloader.sign(photoUrls.get(i));
            } catch (PhotoOutsideStorageException e) {
                return OptionalInt.of(i + 1);
            } catch (RuntimeException e) {
                throw new HighRiskModelException(String.format("Avni could not sign photo %d, so the screening waits: %s", i + 1, e.getMessage()), e);
            }
        }
        return OptionalInt.empty();
    }

    // Written only while the job or Tanuh's service changed the screening last, or, when the job wrote nothing to it
    // before the hand-over (the data quality check off or the service down), while it is still the version listed at
    // listedAt. Anyone else's edit since is left as it is, and read on its next listing. Tanuh's service counts because
    // its result can land before this write. After a job's own write the PATCH reply's time cannot be the baseline, as
    // Avni stamps the change when the save is flushed, after the reply is built; a listed version's time is the server's
    // own.
    private ScreeningOutcome writeCallMade(String uuid, Concept answer, Date listedAt) {
        TanuhConcepts concepts = tanuhContextProvider.getConcepts();
        String callMade = concepts.name(Concept.OCSHR_CALL_MADE);
        GeneralEncounter now = avniEncounterRepository.getGeneralEncounter(uuid);
        boolean unchangedSinceListed = listedAt != null && listedAt.equals(now.getLastModifiedDate());
        if (!unchangedSinceListed && !lastChangedByJobOrModel(now, tanuhContextProvider.get())) {
            if (answer == Concept.YES)
                logger.warn(String.format("Screening %s changed while it was handed over: the call was made, but %s is not written; the newer version is read next", uuid, callMade));
            else
                logger.info(String.format("Screening %s changed while it was handed over: %s not written, the newer version is read next", uuid, callMade));
            return ScreeningOutcome.CHANGED;
        }
        avniEncounterRepository.patch(uuid, Map.of(callMade, concepts.name(answer)));
        logger.info(String.format("Screening %s: %s %s written", uuid, callMade, concepts.name(answer)));
        return ScreeningOutcome.WRITTEN;
    }

    // OCSHR Call Made as written on the screening, read as the job's YES or NO; empty for no answer or any other value.
    private static Optional<Concept> answerOn(Object callMade, TanuhConcepts concepts) {
        if (concepts.name(Concept.YES).equals(callMade)) return Optional.of(Concept.YES);
        if (concepts.name(Concept.NO).equals(callMade)) return Optional.of(Concept.NO);
        return Optional.empty();
    }

    // The job's own writes, and Tanuh's result when high_risk_avni_user names the user it writes as.
    private static boolean lastChangedByJobOrModel(GeneralEncounter s, TanuhConfig config) {
        String by = s.getLastModifiedBy();
        return config.getAvniImplUser().equalsIgnoreCase(by)
                || (config.getHighRiskAvniUser() != null && config.getHighRiskAvniUser().equalsIgnoreCase(by));
    }

    // OCSHR Call Made is empty on the screening, and it is marked QC Pass or the job's record holds a send or an answer
    // for it: a send whose answer was lost is settled, and an answer an edit cleared is written back, whatever the verdict.
    // While qc_blocks_model is not true, a QC Fail waits too (Fathima for Tanuh, 15 Dec 2026, PE-375), but only with
    // every photo uploaded: the QC Fail the job writes for a photo not yet uploaded must keep waiting for the edit that
    // brings it, as handing it over now would find no S3 address and write a No that is final.
    private boolean awaitsHandOver(GeneralEncounter s, TanuhConcepts concepts) {
        if (s.getObservation(concepts.name(Concept.OCSHR_CALL_MADE)) != null) return false;
        Object qcStatus = s.getObservation(concepts.name(Concept.QC_STATUS));
        if (concepts.name(Concept.QC_PASS).equals(qcStatus) || sentScreenings.find(s.getUuid()).isPresent()) return true;
        return concepts.name(Concept.QC_FAIL).equals(qcStatus) && !tanuhContextProvider.get().qcFailBlocksTheModel()
                && PhotoAddresses.firstNotUploaded(OralScreeningInputs.from(s, concepts).getPhotoUrls()).isEmpty();
    }

    // The check is on and the screening has no verdict, as one sent while the data quality service was down (Fathima for
    // Tanuh, 15 Dec 2026, PE-375). Whatever qc_blocks_model says now, so switching it back to true drops no check owed
    // (Adam, 15 Dec 2026, PE-375).
    public boolean owesQualityCheck(GeneralEncounter s) {
        return tanuhContextProvider.get().isDataQualityCheckOn()
                && s.getObservation(tanuhContextProvider.getConcepts().name(Concept.QC_STATUS)) == null;
    }

    // OCSHR Call Made is empty on the screening, and the job's record holds no send for it.
    private boolean neverHandedOver(GeneralEncounter s, TanuhConcepts concepts) {
        return s.getObservation(concepts.name(Concept.OCSHR_CALL_MADE)) == null && sentScreenings.find(s.getUuid()).isEmpty();
    }

    // The photos as Tanuh's model reads them: S3 locations, in order and each once. Empty when there is none, or when
    // any has no S3 location, since sending the rest would hide the photo left out.
    private static Optional<List<String>> imageUris(GeneralEncounter s, TanuhConcepts concepts) {
        OralScreeningInputs inputs = OralScreeningInputs.from(s, concepts);
        return inputs.hasPhotos() ? S3Uris.all(inputs.getPhotoUrls()) : Optional.empty();
    }

    private boolean changedSince(String uuid, Date listedAt) {
        return ScreeningSteps.changedSince(avniEncounterRepository, uuid, listedAt);
    }

    private static ScreeningOutcome changed(String uuid) {
        return ScreeningSteps.changed(logger, WHAT, uuid);
    }

    private static ScreeningOutcome skipped(String uuid, String reason) {
        return ScreeningSteps.skipped(logger, WHAT, uuid, reason);
    }

    private ScreeningOutcome failed(String uuid, String errorTypeName, Exception e) {
        return ScreeningSteps.failed(logger, tanuhErrorService, WHAT, uuid, errorTypeName, e);
    }
}
