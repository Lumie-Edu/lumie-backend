package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.*;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticPendingField;
import com.lumie.ai.application.dto.SemanticSelectionReceipt;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import java.util.List;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.function.Function;
import java.util.UUID;
import java.util.Set;
import java.util.HexFormat;
import java.util.Objects;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.ai.domain.entity.ChatbotTurn.Status;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SemanticExecutionService {
    private final SemanticAttemptFence attempts;
    private final SemanticStateStore states;
    private final SemanticEvidenceStore documents;
    private final SemanticAuthorizationService authorization;
    private final SemanticReaderRegistry readers;
    private final ObjectMapper mapper;
    private final SemanticAnswerRenderer answers;
    private final SemanticReadTransactions readTransactions;
    public SemanticExecutionService(SemanticTurnPersistencePort persistence,SemanticStateStore states,
            SemanticEvidenceStore documents,SemanticAuthorizationService authorization,SemanticReaderRegistry readers,
            ObjectMapper mapper, SemanticReadTransactions readTransactions) {
        this.attempts=new SemanticAttemptFence(persistence); this.states=states; this.documents=documents;
        this.authorization=authorization; this.readers=readers; this.mapper=mapper;
        this.answers=new SemanticAnswerRenderer(result -> reader(result.query()).render(result));
        this.readTransactions = readTransactions;
    }
    @Transactional
    public void authorizeClaim(Long turnId) {
        var turn=lock(turnId);
        authorization.requireActiveActor(turn.getOwnerId());
        if (turn.getSelectionReceiptJson()!=null) requireSelectionReceipt(turn,states.load(turn.getConversation()).state(),authorization.current(turn.getOwnerId()));
    }

    @Transactional
    public ModelContext modelContext(Long turnId,int generation,String token) {
        return claimProjection(turnId,generation,token).context();
    }

    @Transactional
    public ClaimProjection claimProjection(Long turnId,int generation,String token) {
        var turn=lock(turnId);
        requireAttempt(turn,generation,token);
        var loaded=states.load(turn.getConversation());
        var state=loaded.state();
        var scope=scopeForQueries(turn.getOwnerId(),state.activeTask());
        if (loaded.status()==SemanticStateStore.LoadStatus.RECONFIRM) return unavailableProjection(state,TaskReadDisposition.RECONFIRM);
        if (turn.getSelectionReceiptJson()!=null) requireSelectionReceipt(turn,state,scope);
        else if (turn.getSelectionHandle()!=null) return unavailableProjection(state,TaskReadDisposition.RECONFIRM);
        var targets=new ArrayList<TargetHint>();
        var choices=new ArrayList<ChoiceView>();
        var candidates=state.candidateSet();
        if (state.selectedRefs().stream().anyMatch(binding -> !validProjectionBinding(state,binding))) {
            return unavailableProjection(state,TaskReadDisposition.RECONFIRM);
        }
        if (candidates!=null && (candidates.id()==null || candidates.conversationId()!=turn.getConversation().getId()
                || candidates.contextVersion()!=state.contextVersion() || candidates.expiresAt()==null || !candidates.expiresAt().isAfter(Instant.now())
                || candidates.choices().isEmpty() || candidates.choices().size()>20
                || candidates.choices().stream().map(Choice::handle).distinct().count()!=candidates.choices().size()
                || candidates.choices().stream().anyMatch(choice -> choice.handle()==null || choice.handle().isBlank()
                        || choice.handle().length()>128 || !validProjectionBinding(state,new Binding(candidates.slot(),choice.resource()))))) {
            return unavailableProjection(state,TaskReadDisposition.RECONFIRM);
        }
        try {
            for (var binding:state.selectedRefs()) {
                var query=state.activeTask().get(binding.slot().taskIndex());
                var target=reader(query).projectModelTarget(query,binding,scope);
                if (target.isEmpty()) return unavailableProjection(state,TaskReadDisposition.RESTRICTED);
                targets.add(target.get());
            }
            if (candidates!=null) {
                var query=state.activeTask().get(candidates.slot().taskIndex());
                for (var choice:candidates.choices()) {
                    if (!reader(query).authorizeTarget(query,new Binding(candidates.slot(),choice.resource()),scope)) return unavailableProjection(state,TaskReadDisposition.RESTRICTED);
                    choices.add(new ChoiceView(choice.handle(),choice.resource().label(),choice.resource().disambiguators()));
                }
            }
        } catch (com.lumie.common.exception.BusinessException error) {
            return unavailableProjection(state,TaskReadDisposition.RECONFIRM);
        }
        return new ClaimProjection(new ModelContext(2,state.contextVersion(),state.phase(),state.scopeMention(),state.activeTask(),targets,
                state.pendingSlots(),choices,turn.getSelectionReceiptJson()!=null,false,candidates==null?null:candidates.slot(),state.clarificationField()),TaskReadDisposition.AVAILABLE);
    }
    private ClaimProjection unavailableProjection(SemanticConversationState state,TaskReadDisposition disposition) {
        return new ClaimProjection(reconfirmContext(state),disposition);
    }
    private boolean validProjectionBinding(SemanticConversationState state,Binding binding) {
        if (binding==null || binding.slot()==null || binding.slot().slot()==null || binding.resource()==null) return false;
        var slot=binding.slot();
        try { SemanticContextTransitions.validateSlot(state,slot); }
        catch (IllegalArgumentException error) { return false; }
        if (binding.resource().kind() != SemanticContextTransitions.kindFor(slot.slot())) return false;
        var query=state.activeTask().get(slot.taskIndex());
        return switch(query) {
            case SemanticQuery.ExamStatistics exam when slot.slot()==Slot.CLASS_SCOPE -> slot.ordinal()<exam.classScope().size();
            case SemanticQuery.DistinctStudents union -> slot.ordinal()<union.classes().size();
            default -> true;
        };
    }

    private ModelContext reconfirmContext(SemanticConversationState state) {
        return new ModelContext(2,state.contextVersion(),Phase.IDLE,Scope.UNSPECIFIED,List.of(),List.of(),List.of(),List.of(),false,true);
    }

    /** Caller holds the conversation lock; selection and turn/outbox creation commit together. */
    @Transactional(propagation = Propagation.MANDATORY)
    public SemanticSelectionReceipt selectCandidate(com.lumie.ai.domain.entity.ChatbotConversation conversation,Long actorId,String handle) {
        if (!conversation.getOwnerId().equals(actorId) || !conversation.getExpiresAt().isAfter(Instant.now())) throw denied();
        var loaded=states.load(conversation);
        if (loaded.status()!=SemanticStateStore.LoadStatus.READY) throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT);
        var current=loaded.state();
        var chosen=SemanticContextTransitions.choose(current,conversation.getId(),current.contextVersion(),handle,Instant.now())
                .orElseThrow(() -> new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT));
        var candidates=current.candidateSet();
        if (candidates.slot().taskIndex()<0 || candidates.slot().taskIndex()>=current.activeTask().size()) throw invalid();
        var query=current.activeTask().get(candidates.slot().taskIndex());
        var binding=chosen.selectedRefs().stream().filter(item -> item.slot().equals(candidates.slot())).findFirst().orElseThrow(SemanticExecutionService::invalid);
        var scope=authorization.current(actorId);
        if (!reader(query).authorizeTarget(query,binding,scope)) throw denied();
        var saved=states.write(conversation,current.contextVersion(),chosen);
        return new SemanticSelectionReceipt(1,current.taskId(),candidates.id(),current.contextVersion(),saved.contextVersion(),handle,query,binding);
    }

    @Transactional
    public ModelContext selectCandidate(Long turnId,Selection request) {
        var turn=lock(turnId);
        requireAttempt(turn,request.generation(),request.attemptToken());
        var current=states.load(turn.getConversation()).state();
        if (turn.getSelectionReceiptJson()!=null) {
            var receipt=requireSelectionReceipt(turn,current,authorization.current(turn.getOwnerId()));
            if (!receipt.handle().equals(request.handle())
                    || (request.contextVersion()!=receipt.sourceContextVersion() && request.contextVersion()!=current.contextVersion())) {
                throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT);
            }
        } else {
            if (current.contextVersion()!=request.contextVersion() || documents.load(turn).isPresent()
                    || turn.getSelectionHandle()!=null) throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT);
            var receipt=selectCandidate(turn.getConversation(),turn.getOwnerId(),request.handle());
            turn.recordSelectionReceipt(SemanticStorageJson.encode(receipt));
        }
        return modelContext(turnId,request.generation(),request.attemptToken());
    }

    private SemanticSelectionReceipt requireSelectionReceipt(ChatbotTurn turn,SemanticConversationState state,AccessScope scope) {
        SemanticSelectionReceipt receipt;
        var checkpoint=turn.getSelectionReceiptJson();
        if (checkpoint==null || !checkpoint.isObject()) throw invalid();
        try { receipt=SemanticStorageJson.decode(checkpoint, SemanticSelectionReceipt.class); }
        catch (IllegalArgumentException error) { throw invalid(); }
        var slot=receipt.binding().slot();
        if (!Objects.equals(state.taskId(),receipt.taskId()) || slot.taskIndex()<0 || slot.taskIndex()>=state.activeTask().size()
                || !receipt.query().equals(state.activeTask().get(slot.taskIndex()))) throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT);
        var binding=state.selectedRefs().stream().filter(item -> item.slot().equals(slot)
                && item.resource().kind()==receipt.binding().resource().kind()
                && item.resource().id()==receipt.binding().resource().id()).findFirst()
                .orElseThrow(() -> new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT));
        if (!reader(receipt.query()).authorizeTarget(receipt.query(),binding,scope)) throw denied();
        return receipt;
    }

    @Transactional
    public Prepared prepare(Long turnId,Prepare request) {
        var turn=lock(turnId);
        requireAttempt(turn,request.generation(),request.attemptToken());
        var current=states.load(turn.getConversation()).state();
        String fingerprint=fingerprint(request);
        var prior=documents.load(turn);
        if (prior.isPresent()) {
            var document=prior.get();
            var prepared = requirePreparedState(turn, request.attemptToken(), document, current);
            if (!matchesFingerprint(document.prepareFingerprint(), fingerprint, request)) throw invalid();
            var scope=scopeForQueries(turn.getOwnerId(),prepared.activeTask());
            for (var plan:prepared.plans()) requireAuthorized(plan,scope);
            requireNoticesVisible(document,scope);
            return preparedView(prepared,document.notices());
        }
        if (current.contextVersion()!=request.contextVersion()) throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT);
        if (current.phase()==Phase.WAITING_FOR_CONSTRAINT
                && request.mode()!=Mode.NEW && request.mode()!=Mode.RESUME) throw invalid();
        if (request.queries().stream().anyMatch(SemanticQuery.CurrentAccountDetails.class::isInstance)
                && (request.mode()!=Mode.RESUME || current.clarificationField()!=SemanticPendingField.AUTH_READ_DETAIL)) {
            throw invalid();
        }
        if (request.queries().stream().anyMatch(SemanticQuery.ScheduleInputDraft.class::isInstance)) {
            throw invalid();
        }
        if (request.queries().stream().anyMatch(SemanticQuery.AssignmentAtomicRead.class::isInstance)) {
            var field=current.clarificationField();
            if (request.mode()!=Mode.RESUME || field==null || !field.assignmentInput()) throw invalid();
        }
        SemanticConversationState next;
        try {
            next=switch(request.mode()) {
                case NEW -> SemanticContextTransitions.begin(current,request.queries(),request.scope());
                case RESUME -> SemanticContextTransitions.resume(current,request.queries(),request.scope());
                case REFINE -> SemanticContextTransitions.refine(current,request.queries(),request.scope());
                case REPEAT -> SemanticContextTransitions.repeat(current,request.queries(),request.scope());
                case NEXT_PAGE -> SemanticContextTransitions.exhaustedPage(current,request.queries(),request.scope());
            };
        } catch (IllegalArgumentException error) { throw invalid(); }
        var scope=scopeForQueries(turn.getOwnerId(),next.activeTask());
        var plans=new ArrayList<ResolvedPlan>();
        var notices=new ArrayList<Notice>();
        if (next.scopeMention()!=Scope.OTHER && request.mode()==Mode.NEXT_PAGE) {
            notices.add(new Notice(0,Resolution.EXHAUSTED,null,List.of(),scope,request.queries().getFirst()));
        } else if (next.scopeMention()!=Scope.OTHER) {
            for (int index=0;index<request.queries().size();index++) {
                var query=request.queries().get(index);
                var reader=reader(query);
                var material=reader.prepare(query,index,scope,next);
                if (material.resolution()==Resolution.READY) {
                    var plan=new ResolvedPlan(UUID.randomUUID(),index,query,material.resources(),material.population(),scope.stamp());
                    requireAuthorized(plan,scope);
                    plans.add(plan);
                } else {
                    notices.add(new Notice(index,material.resolution(),material.slot(),material.choices(),scope,query));
                    if (material.resolution()==Resolution.SELECTION) {
                        for (var choice:material.choices()) {
                            if (!reader.authorizeTarget(query,new Binding(material.slot(),choice.resource()),scope)) throw denied();
                        }
                        next=SemanticContextTransitions.waitForSelection(next,turn.getConversation().getId(),material.slot(),material.choices(),Instant.now().plusSeconds(120));
                    } else if (material.slot()!=null) {
                        boolean unresolvedClassQualifier = request.mode()==Mode.RESUME && request.queries().size()==1
                                && current.phase()==Phase.WAITING_FOR_TARGET && material.slot().slot()==Slot.STUDENT
                                && SemanticContextTransitions.addsStudentScoreClass(current.activeTask().getFirst(),query);
                        next=unresolvedClassQualifier?current:SemanticContextTransitions.waitForTarget(next,material.slot());
                    }
                }
            }
            next=SemanticContextTransitions.resolved(next,plans);
        } else {
            notices.add(new Notice(0,Resolution.LIMITED,null,List.of(),scope,request.queries().getFirst()));
        }
        var prepared = states.prepare(current, next);
        documents.write(turn,new Document(2,turn.getGeneration(),digest(request.attemptToken()),
                prepared.taskId(),prepared.contextVersion(),fingerprint,
                prepared.plans().stream().map(ResolvedPlan::id).toList(),List.of(),null,null,notices,prepared));
        return preparedView(prepared,notices);
    }

    @Transactional(propagation = Propagation.NEVER)
    public EvidenceView read(Long turnId, Read request) {
        var work = readTransactions.withAttemptLock(() -> {
            var attempt = inspectRead(turnId, request);
            if (attempt.existing() != null) {
                return new ReadWork(attempt.turn().getOwnerId(), attempt.plan(), attempt.state().activeTask(),
                        replayEvidence(attempt));
            }
            return new ReadWork(attempt.turn().getOwnerId(), attempt.plan(), attempt.state().activeTask(), null);
        });
        if (work.replay() != null) return work.replay();

        var result = readTransactions.readSnapshot(() -> {
            var scope = scopeForQueries(work.actorId(), work.queries());
            requireAuthorized(work.plan(), scope);
            return reader(work.plan().query()).read(work.plan(), scope);
        });

        return readTransactions.withAttemptLock(() -> {
            var attempt = inspectRead(turnId, request);
            if (!work.plan().equals(attempt.plan()) || !work.actorId().equals(attempt.turn().getOwnerId())
                    || !work.queries().equals(attempt.state().activeTask())) throw stale();
            if (attempt.existing() != null) return replayEvidence(attempt);
            return storeRead(attempt, request, result);
        });
    }

    private record ReadWork(Long actorId, ResolvedPlan plan, List<SemanticQuery> queries, EvidenceView replay) {}

    private record ReadAttempt(ChatbotTurn turn, Document document, SemanticConversationState state,
            ResolvedPlan plan, Evidence existing) {}

    private ReadAttempt inspectRead(Long turnId, Read request) {
        var turn = lock(turnId);
        requireAttempt(turn, request.generation(), request.attemptToken());
        var document = documents.load(turn).orElseThrow(SemanticExecutionService::invalid);
        var state = requirePreparedState(turn, request.attemptToken(), document, states.load(turn.getConversation()).state());
        if (request.contextVersion() != state.contextVersion() || !document.planIds().contains(request.planId())) {
            throw invalid();
        }
        var plan = state.plans().stream().filter(item -> item.id().equals(request.planId())).findFirst()
                .orElseThrow(SemanticExecutionService::invalid);
        if (!plan.query().equals(request.query())) throw invalid();
        var existing = document.evidence().stream().filter(item -> item.planId().equals(plan.id())).findFirst();
        if (existing.isEmpty() && (document.evidence().size() >= 2
                || document.evidence().stream().anyMatch(item -> item.lookupId().equals(request.lookupId())))) throw invalid();
        return new ReadAttempt(turn, document, state, plan, existing.orElse(null));
    }

    private AccessScope currentReadScope(ReadAttempt attempt) {
        var scope = scopeForQueries(attempt.turn().getOwnerId(), attempt.state().activeTask());
        requireAuthorized(attempt.plan(), scope);
        return scope;
    }

    private EvidenceView replayEvidence(ReadAttempt attempt) {
        requireEvidenceVisible(attempt.existing(), currentReadScope(attempt));
        return evidenceView(attempt.existing());
    }

    private EvidenceView storeRead(ReadAttempt attempt, Read request, Result result) {
        var scope = currentReadScope(attempt);
        var plan = attempt.plan();
        var valueType = reader(plan.query()).valueType(plan.query());
        if (result == null || !plan.query().metric().equals(result.metric()) || !plan.query().equals(result.query())
                || !plan.population().equals(result.population()) || !plan.resources().equals(result.resources())
                || !validResultScope(plan, scope, result) || result.asOf() == null
                || valueType == null || !valueType.isInstance(result.values())
                || (result.complete() && !result.authorization().complete())) {
            throw new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH);
        }
        var evidence = new Evidence(UUID.randomUUID().toString(), plan.id(), request.lookupId(), plan.taskIndex(), result);
        var stored = new ArrayList<>(attempt.document().evidence());
        stored.add(evidence);
        documents.write(attempt.turn(), attempt.document().withEvidence(stored));
        return evidenceView(evidence);
    }

    @Transactional
    public Receipt conclude(Long turnId,Conclude request) {
        var turn=lock(turnId);
        authorization.requireActiveActor(turn.getOwnerId());
        // Conclude construction owns fact-template rejection; these rules depend on the workflow.
        if ((request.scope()==Scope.OTHER && request.templateCode()!=Template.LIMITED)
                || (request.disposition()==Disposition.KEEP_PENDING && request.templateCode()!=Template.CLARIFICATION)) throw invalid();
        String completionFingerprint=fingerprint(request);
        var finalized=documents.loadOutput(turn);
        if (finalized.isPresent()) return replayOutput(turn,finalized.get(),request.generation(),request.attemptToken(),
                request.completionId(),completionFingerprint,request,CompletionKind.NO_READ,null);
        var prior=documents.load(turn);
        if (prior.isPresent()) {
            var document=prior.get();
            if (turn.status() == Status.COMPLETED && document.generation()==request.generation()
                    && document.tokenDigest().equals(digest(request.attemptToken()))
                    && Objects.equals(document.completionId(),request.completionId())
                    && matchesFingerprint(document.completionFingerprint(), completionFingerprint, request)
                    && document.planIds().isEmpty() && document.evidence().isEmpty()) {
                documents.complete(turn,document,CompletionKind.NO_READ,turn.getResponseJson(),turn.getFinishedAt());
                return new Receipt("completed",turn.getId(),turn.getStatus());
            }
            throw invalid();
        }
        requireAttempt(turn,request.generation(),request.attemptToken());
        var current=states.load(turn.getConversation()).state();
        if (current.contextVersion()!=request.contextVersion()) throw new AiException(AiErrorCode.CONVERSATION_STATE_CONFLICT);
        if (request.templateCode()==Template.DRAFT_CANCELLED) {
            requireCancellableDraft(current,authorization.current(turn.getOwnerId()));
        }
        var saved=current;
        var pendingQuery=request.pendingQuery();
        var field=request.pendingField()==null?SemanticPendingField.SCORE:request.pendingField();
        var waiting=pendingQuery==null?null:authorizePendingCondition(turn,current,pendingQuery,request.scope(),field);
        if (waiting!=null) {
            saved=states.write(turn.getConversation(),current.contextVersion(),waiting);
        } else if (request.disposition()==Disposition.KEEP_PENDING) {
            boolean pending=current.phase()==Phase.WAITING_FOR_TARGET || current.phase()==Phase.WAITING_FOR_SELECTION
                    || current.phase()==Phase.WAITING_FOR_CONSTRAINT
                    || (current.phase()==Phase.RESOLVING && !current.selectedRefs().isEmpty());
            if (!pending || (request.scope()!=Scope.UNSPECIFIED && request.scope()!=current.scopeMention())) throw invalid();
        } else {
            var empty=new SemanticConversationState(2,current.contextVersion()+1,Phase.COMPLETED,UUID.randomUUID(),
                    List.of(),List.of(),List.of(),null,null,List.of(),List.of(),ReferenceTask.empty(),request.scope());
            saved=states.write(turn.getConversation(),current.contextVersion(),empty);
        }
        var document=new Document(2,turn.getGeneration(),digest(request.attemptToken()),saved.taskId(),saved.contextVersion(),
                "no_read:"+completionFingerprint,List.of(),List.of(),request.completionId(),completionFingerprint,List.of());
        var pendingField=saved.clarificationField();
        String targetPrompt=request.disposition()==Disposition.KEEP_PENDING
                && saved.phase()==Phase.WAITING_FOR_TARGET && saved.activeTask().size()==1
                ?SemanticAnswerRenderer.readTargetPrompt(saved.activeTask().getFirst()):null;
        var answer=request.templateCode()==Template.CLARIFICATION && pendingField!=null
                ?answers.conditionClarification(pendingField)
                :targetPrompt!=null?answers.readTargetClarification(targetPrompt)
                :request.clarificationFields().isEmpty()?answers.render(document,request.templateCode(),List.of())
                                                       :answers.clarification(request.clarificationFields());
        documents.complete(turn,document,CompletionKind.NO_READ,SemanticStorageJson.encode(answer),Instant.now());
        return new Receipt("completed",turn.getId(),turn.getStatus());
    }

    private SemanticConversationState authorizePendingCondition(ChatbotTurn turn,SemanticConversationState current,
            SemanticQuery query,Scope mention,SemanticPendingField field) {
        var pending=List.of(query);
        var scope=scopeForQueries(turn.getOwnerId(),pending);
        var reader=reader(query);
        var material=reader.prepare(query,0,scope,SemanticContextTransitions.begin(current,pending,mention));
        if (material.resolution()!=Resolution.READY || !reader.authorizeCanonical(query,material.population(),
                material.resources().stream().map(binding -> CanonicalReference.from(binding.resource())).toList(),scope)) {
            return null;
        }
        return SemanticContextTransitions.waitForCondition(current,query,material.resources(),mention,field);
    }

    private static void requireCancellableDraft(SemanticConversationState state,AccessScope scope) {
        if (state.phase()!=Phase.COMPLETED || state.activeTask().size()!=1
                || !(state.activeTask().getFirst() instanceof SemanticQuery.AnnouncementDraft draft)
                || state.lastSuccessfulPlan().size()!=1) throw invalid();
        var completed=state.lastSuccessfulPlan().getFirst();
        if (!completed.query().equals(draft) || !"announcement_draft".equals(completed.population())
                || !completed.authorization().equals(scope.stamp())
                || !List.of("OWNER","MANAGER").contains(scope.role())) throw invalid();
    }

    @Transactional
    public Receipt complete(Complete request) {
        if (request.templateCode()==Template.DRAFT_CANCELLED || request.templateCode()==Template.REVIEW_DELETE_NEEDS_SELECTION) throw invalid();
        var turn=lock(request.turnId());
        String completionFingerprint=fingerprint(request);
        var finalized=documents.loadOutput(turn);
        if (finalized.isPresent()) {
            var output=finalized.get();
            return replayOutput(turn,output,request.generation(),request.attemptToken(),
                    request.completionId(),completionFingerprint,request,CompletionKind.READ,scopeForOutput(turn.getOwnerId(),output));
        }
        var document=documents.load(turn).orElseThrow(SemanticExecutionService::invalid);
        if (document.generation()!=request.generation() || !document.tokenDigest().equals(digest(request.attemptToken()))) throw stale();
        if (turn.status() == Status.COMPLETED) {
            if (!Objects.equals(document.completionId(),request.completionId())
                    || !matchesFingerprint(document.completionFingerprint(), completionFingerprint, request)) throw invalid();
            var scope=scopeForDocument(turn.getOwnerId(),document);
            for (var evidence:document.evidence()) requireEvidenceVisible(evidence,scope);
            requireNoticesVisible(document,scope);
            documents.complete(turn,document,CompletionKind.READ,turn.getResponseJson(),turn.getFinishedAt());
            return new Receipt("completed",turn.getId(),turn.getStatus());
        }
        requireAttempt(turn,request.generation(),request.attemptToken());
        var current = requirePreparedState(turn, request.attemptToken(), document, states.load(turn.getConversation()).state());
        if (!"completed".equals(request.outcome())) throw invalid();
        var scope=scopeForQueries(turn.getOwnerId(),current.activeTask());
        var storedIds=document.evidence().stream().map(Evidence::evidenceId).collect(java.util.stream.Collectors.toSet());
        if (request.evidenceIds().size()!=storedIds.size() || !storedIds.equals(Set.copyOf(request.evidenceIds()))) throw invalid();
        for (var evidence:document.evidence()) requireEvidenceVisible(evidence,scope);
        requireNoticesVisible(document,scope);
        if (request.templateCode()==Template.EVIDENCE && document.evidence().isEmpty()) throw invalid();
        if (!document.evidence().isEmpty() && request.templateCode()!=Template.EVIDENCE && request.templateCode()!=Template.UNAVAILABLE) throw invalid();
        var answer=answers.render(document,request.templateCode(),current.plans());
        Phase phase=current.candidateSet()!=null ? Phase.WAITING_FOR_SELECTION
                : !current.pendingSlots().isEmpty() ? Phase.WAITING_FOR_TARGET : Phase.COMPLETED;
        var completed=new SemanticConversationState(2,current.contextVersion(),phase,current.taskId(),current.activeTask(),
                current.selectedRefs(),current.pendingSlots(),current.candidateSet(),current.continuation(),current.plans(),
                document.evidence().isEmpty() ? current.lastSuccessfulPlan() : current.plans().stream()
                        .filter(plan -> document.evidence().stream().anyMatch(item -> item.planId().equals(plan.id()))).toList(),current.referenceTask(),current.scopeMention());
        var saved = document.preparedState() == null
                ? states.write(turn.getConversation(), current.contextVersion(), completed)
                : states.completePrepared(turn.getConversation(), completed);
        var completedDocument=new Document(2,document.generation(),document.tokenDigest(),document.taskId(),saved.contextVersion(),
                document.prepareFingerprint(),document.planIds(),document.evidence(),request.completionId(),completionFingerprint,document.notices());
        documents.complete(turn,completedDocument,CompletionKind.READ,SemanticStorageJson.encode(answer),Instant.now());
        return new Receipt("completed",turn.getId(),turn.getStatus());
    }

    @Transactional(readOnly = true)
    public boolean canView(ChatbotTurn turn, Long actorId) {
        return canView(turn, actorId, requireCohort -> currentScope(actorId, requireCohort));
    }

    @Transactional(readOnly = true)
    public Set<Long> visibleHistoryTurnIds(List<ChatbotTurn> turns, Long actorId) {
        var scopes = new HashMap<Boolean, AccessScope>();
        Function<Boolean, AccessScope> current = requireCohort -> scopes.computeIfAbsent(requireCohort,
                required -> currentScope(actorId, required));
        return turns.stream().filter(turn -> canView(turn, actorId, current))
                .map(ChatbotTurn::getId).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private boolean canView(ChatbotTurn turn, Long actorId, Function<Boolean, AccessScope> current) {
        if (!turn.getOwnerId().equals(actorId)) return false;
        try {
            var output = documents.loadOutput(turn);
            if (output.isPresent()) {
                var saved = output.orElseThrow();
                requireOutputVisible(saved, current.apply(requiresCohort(saved)));
                return true;
            }
            var document = documents.load(turn).orElseThrow(SemanticExecutionService::invalid);
            var scope = current.apply(requiresCohort(document));
            for (var evidence : document.evidence()) requireEvidenceVisible(evidence, scope);
            requireNoticesVisible(document, scope);
            return true;
        } catch (AiException | IllegalArgumentException error) {
            // Invalid snapshots and revoked scope expose no historical facts.
            return false;
        }
    }

    private AccessScope currentScope(Long actorId, boolean requireCohort) {
        return requireCohort ? authorization.current(actorId) : authorization.currentPrincipal(actorId);
    }

    private AccessScope scopeForQueries(Long actorId, List<SemanticQuery> queries) {
        return currentScope(actorId, queries.stream().anyMatch(query -> !(query instanceof SemanticQuery.PrincipalScoped)));
    }

    private AccessScope scopeForDocument(Long actorId, Document document) {
        return currentScope(actorId, requiresCohort(document));
    }

    private static boolean requiresCohort(Document document) {
        return document.evidence().stream().anyMatch(item -> hasCohort(item.result().authorization())
                        || (item.result().query() != null && !(item.result().query() instanceof SemanticQuery.PrincipalScoped)))
                || document.notices().stream().anyMatch(notice -> hasCohort(notice.authorization())
                        || (notice.query() != null && !(notice.query() instanceof SemanticQuery.PrincipalScoped)));
    }

    private AccessScope scopeForOutput(Long actorId, OutputDocument output) {
        return currentScope(actorId, requiresCohort(output));
    }

    private static boolean requiresCohort(OutputDocument output) {
        return output.scopes().stream().anyMatch(section -> hasCohort(section.authorization())
                        || !(section.query() instanceof SemanticQuery.PrincipalScoped))
                || output.notices().stream().anyMatch(notice -> hasCohort(notice.authorization())
                        || (notice.query() != null && !(notice.query() instanceof SemanticQuery.PrincipalScoped)));
    }

    private static boolean hasCohort(AccessScope scope) {
        return !scope.classIds().isEmpty() || !scope.studentIds().isEmpty();
    }

    private Receipt replayOutput(ChatbotTurn turn,OutputDocument output,int generation,String token,
            String completionId,String completionFingerprint,Object request,CompletionKind kind,AccessScope scope) {
        if (turn.status() != Status.COMPLETED || output.generation()!=turn.getGeneration()
                || output.generation()!=generation || !output.tokenDigest().equals(digest(token))) throw stale();
        if (output.completionKind()!=kind || !Objects.equals(output.completionId(),completionId)
                || !matchesFingerprint(output.completionFingerprint(), completionFingerprint, request)) throw invalid();
        if (scope!=null) requireOutputVisible(output,scope);
        return new Receipt("completed",turn.getId(),turn.getStatus());
    }
    private void requireOutputVisible(OutputDocument output,AccessScope scope) {
        for (var section:output.scopes()) {
            if ((scope.role().equals("INSTRUCTOR") && section.query() instanceof SemanticQuery.FindStudent && section.disclosureVersion()<2)
                    || !scope.covers(section.authorization())
                    || !reader(section.query()).authorizeCanonical(section.query(),section.population(),section.references(),scope)) throw denied();
        }
        for (var notice:output.notices()) {
            if (!scope.covers(notice.authorization())) throw denied();
            for (var reference:notice.references()) {
                if (!reader(notice.query()).authorizeReference(notice.query(),reference,scope)) throw denied();
            }
        }
    }

    private ChatbotTurn lock(Long turnId) {
        return attempts.lock(turnId);
    }
    private void requireAttempt(ChatbotTurn turn,int generation,String token) {
        attempts.requireAttempt(turn,generation,token);
    }
    private SemanticConversationState requirePreparedState(ChatbotTurn turn, String token, Document document,
            SemanticConversationState committed) {
        // Older in-flight documents already published their prepared state to the conversation.
        var prepared = document.preparedState();
        var state = prepared == null ? committed : prepared;
        if (document.generation() != turn.getGeneration() || !document.tokenDigest().equals(digest(token))
                || (prepared != null && (prepared.schemaVersion() != 2
                        || prepared.contextVersion() != committed.contextVersion() + 1))
                || !Objects.equals(document.taskId(), state.taskId()) || document.contextVersion() != state.contextVersion()
                || !document.planIds().equals(state.plans().stream().map(ResolvedPlan::id).toList())) {
            throw stale();
        }
        return state;
    }
    private void requireAuthorized(ResolvedPlan plan,AccessScope scope) {
        var prior=plan.authorization();
        if (!scope.stamp().equals(prior)
                || !reader(plan.query()).authorize(plan,scope)) throw denied();
    }
    private void requireEvidenceVisible(Evidence evidence,AccessScope scope) {
        var result=evidence.result();
        if (scope.role().equals("INSTRUCTOR") && result.query() instanceof SemanticQuery.FindStudent
                && !result.hasVerifiedStudentDisclosure()) throw denied();
        if (!scope.covers(result.authorization())) throw denied();
        var historical=new ResolvedPlan(evidence.planId(),evidence.taskIndex(),result.query(),result.resources(),result.population(),result.authorization().stamp());
        if (!reader(result.query()).authorize(historical,scope)) throw denied();
    }
    private boolean validResultScope(ResolvedPlan plan,AccessScope current,Result result) {
        var applied=result.authorization();
        if (applied==null || !current.covers(applied) || !current.role().equals(applied.role())
                || applied.classIds().stream().distinct().count()!=applied.classIds().size()
                || applied.studentIds().stream().distinct().count()!=applied.studentIds().size()) return false;
        var classes=plan.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.CLASS).map(Resource::id).collect(java.util.stream.Collectors.toSet());
        if (plan.query() instanceof SemanticQuery.FindStudent) {
            plan.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.STUDENT)
                    .flatMap(ref -> ref.disclosedClassIds().stream()).forEach(classes::add);
            if (current.role().equals("INSTRUCTOR") && !result.hasVerifiedStudentDisclosure()) return false;
        }
        var students=plan.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.STUDENT).map(Resource::id).collect(java.util.stream.Collectors.toSet());
        if (plan.resources().isEmpty()) return current.equals(applied);
        if (!classes.equals(Set.copyOf(applied.classIds()))) return false;
        if (!students.isEmpty() && !students.equals(Set.copyOf(applied.studentIds()))) return false;
        if (result.values() instanceof Students rows) {
            return rows.totalCount()==applied.studentIds().size()
                    && rows.students().stream().allMatch(row -> applied.studentIds().contains(row.id()))
                    && rows.students().stream().map(StudentRow::id).distinct().count()==rows.students().size();
        }
        if (plan.query() instanceof SemanticQuery.ClassMembers members && members.countOnly()
                && result.values() instanceof Count count) {
            return current.role().equals("INSTRUCTOR")
                    ? count.count() == applied.studentIds().size()
                    : applied.studentIds().isEmpty();
        }
        if (plan.query() instanceof SemanticQuery.DistinctStudents && result.values() instanceof Count count) {
            return count.count()==applied.studentIds().size();
        }
        if (result.values() instanceof SubmissionStats submission) {
            return submission.recipientCount()==applied.studentIds().size()
                    && submission.unsubmitted().stream().allMatch(row -> applied.studentIds().contains(row.id()));
        }
        if (result.values() instanceof StudentScores scores) {
            var exams=plan.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.EXAM).map(Resource::id).collect(java.util.stream.Collectors.toSet());
            return scores.studentId()!=null && students.equals(Set.of(scores.studentId())) && scores.totalCount()>=scores.scores().size()
                    && (exams.isEmpty() || scores.scores().stream().allMatch(row -> exams.contains(row.examId())));
        }
        return true;
    }
    private SemanticDomainReader reader(SemanticQuery query) {
        return readers.forQuery(query);
    }
    private Prepared preparedView(SemanticConversationState state,List<Notice> notices) {
        String status=notices.isEmpty() ? "ready" : !state.plans().isEmpty() ? "partial"
                : notices.stream().anyMatch(notice -> notice.resolution()==Resolution.LIMITED || notice.resolution()==Resolution.EXHAUSTED) ? "limited"
                : notices.stream().anyMatch(notice -> notice.resolution()==Resolution.NOT_FOUND) ? "not_found" : "clarification";
        return new Prepared(status,state.contextVersion(),state.taskId(),
                state.plans().stream().map(plan -> new PlanView(plan.id(),plan.taskIndex(),plan.query(),plan.population())).toList(),SemanticAnswerRenderer.choiceViews(notices));
    }
    private void requireNoticesVisible(Document document,AccessScope scope) {
        for (var notice:document.notices()) {
            if (!scope.covers(notice.authorization())) throw denied();
            if (notice.choices().isEmpty()) continue;
            var query=notice.query();
            if (query==null) throw invalid();
            for (var choice:notice.choices()) {
                if (!reader(query).authorizeTarget(query,new Binding(notice.slot(),choice.resource()),scope)) throw denied();
            }
        }
    }
    private EvidenceView evidenceView(Evidence evidence) {
        var result=evidence.result();
        var values = SemanticEvidenceProjection.forModel(result.values());
        return new EvidenceView(evidence.evidenceId(),evidence.planId(),result.metric(),"success",result.complete()?"complete":"partial",
                result.population(),result.query(),values,result.asOf());
    }
    private static String fingerprint(Object value) {
        return digest(SemanticStorageJson.encode(value).toString());
    }

    private boolean matchesFingerprint(String stored, String expected, Object request) {
        // Existing attempts and receipts may contain a fingerprint written by the old HTTP mapper.
        return stored != null && (stored.equals(expected) || stored.equals(digest(mapper.valueToTree(request).toString())));
    }
    private static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException error) { throw new IllegalStateException("SHA-256 is unavailable",error); }
    }
    private static AiException invalid() { return new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID); }
    private static AiException denied() { return new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED); }
    private static AiException stale() { return new AiException(AiErrorCode.STALE_ASSISTANT_ATTEMPT); }
}
