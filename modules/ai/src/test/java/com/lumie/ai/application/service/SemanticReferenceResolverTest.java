package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.service.SemanticReferenceResolver.Matches;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SemanticReferenceResolverTest {
    private final SemanticReferenceResolver resolver=new SemanticReferenceResolver();
    private final PendingSlot slot=new PendingSlot(0,Slot.CLASS,0);
    private final Resource a=new Resource(Kind.CLASS,301,"A반",List.of("강사 가"));
    private final Resource b=new Resource(Kind.CLASS,302,"A반",List.of("강사 나"));
    @Test void missingMentionDoesNotLookupOrInventAContextTarget() {
        var calls=new AtomicInteger();
        var found=resolver.resolve(null,slot,Kind.CLASS,false,SemanticConversationState.empty(0),name -> { calls.incrementAndGet();return new Matches(List.of(a),true); },Optional::of);
        assertThat(found.unresolved().resolution()).isEqualTo(Resolution.MISSING);
        assertThat(calls).hasValue(0);
    }
    @Test void exactNameZeroAndMultipleMatchesStayDistinct() {
        var mention=new SemanticQuery.Target("A반",false);
        var empty=resolver.resolve(mention,slot,Kind.CLASS,false,SemanticConversationState.empty(0),name -> new Matches(List.of(),true),Optional::of);
        assertThat(empty.unresolved().resolution()).isEqualTo(Resolution.NOT_FOUND);
        var ambiguous=resolver.resolve(mention,slot,Kind.CLASS,false,SemanticConversationState.empty(0),name -> new Matches(List.of(a,b),true),Optional::of);
        assertThat(ambiguous.unresolved().resolution()).isEqualTo(Resolution.SELECTION);
        assertThat(ambiguous.unresolved().choices()).hasSize(2);
        assertThat(ambiguous.resources()).isEmpty();
    }
    @Test void incompleteLookupCannotClaimNoMatches() {
        var found=resolver.resolve(new SemanticQuery.Target("A반",false),slot,Kind.CLASS,false,SemanticConversationState.empty(0),name -> new Matches(List.of(),false),Optional::of);
        assertThat(found.unresolved().resolution()).isEqualTo(Resolution.LIMITED);
    }
    @Test void selectedCanonicalRefIsReauthorizedAndNotSearchedAgainByName() {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        var state=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query));
        state=new SemanticConversationState(2,state.contextVersion(),Phase.RESOLVING,state.taskId(),state.activeTask(),List.of(new Binding(slot,b)),List.of(),null,null,List.of(),List.of(),ReferenceTask.empty(),com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope.UNSPECIFIED);
        var calls=new AtomicInteger();
        var found=resolver.resolve(query.classTarget(),slot,Kind.CLASS,false,state,name -> { calls.incrementAndGet(); return new Matches(List.of(a,b),true); },Optional::of);
        assertThat(found.resources()).containsExactly(b);
        assertThat(found.unresolved()).isNull();
        assertThat(calls).hasValue(0);
        var denied=resolver.resolve(query.classTarget(),slot,Kind.CLASS,false,state,name -> new Matches(List.of(a,b),true),ref -> Optional.empty());
        assertThat(denied.unresolved().resolution()).isEqualTo(Resolution.LIMITED);
    }
    @Test void aContextGroupIsNotSilentlyReducedToItsFirstResource() {
        var query=new SemanticQuery.DistinctStudents(List.of(new SemanticQuery.Target("A반",false),new SemanticQuery.Target("B반",false)));
        var prior=new ResolvedPlan(UUID.randomUUID(),0,query,List.of(new Binding(new PendingSlot(0,Slot.CLASSES,0),a),new Binding(new PendingSlot(0,Slot.CLASSES,1),b)),"class_union",new AuthorizationStamp(7,41,"OWNER",List.of()));
        var state=new SemanticConversationState(2,0,Phase.IDLE,null,List.of(),List.of(),List.of(),null,null,List.of(),List.of(prior),new ReferenceTask(UUID.randomUUID(),prior.resources()),com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope.UNSPECIFIED);
        var group=resolver.resolve(new SemanticQuery.Target(null,true),new PendingSlot(0,Slot.CLASSES,0),Kind.CLASS,true,state,name -> new Matches(List.of(),true),Optional::of);
        assertThat(group.resources()).containsExactly(a,b);
        var singular=resolver.resolve(new SemanticQuery.Target(null,true),slot,Kind.CLASS,false,state,name -> new Matches(List.of(),true),Optional::of);
        assertThat(singular.unresolved().resolution()).isEqualTo(Resolution.SELECTION);
    }

    @Test void explicitMissingTargetReplacesOlderSuccessfulReferenceContext() {
        var prepared=preparedClass(a);
        var prior=new SemanticConversationState(2,prepared.contextVersion(),Phase.COMPLETED,prepared.taskId(),prepared.activeTask(),prepared.selectedRefs(),List.of(),null,null,prepared.plans(),prepared.plans(),prepared.referenceTask(),prepared.scopeMention());
        var missing=new SemanticQuery.ClassMembers(new SemanticQuery.Target("없는 반",false),0);
        var failed=SemanticContextTransitions.begin(prior,List.of(missing));
        var next=SemanticContextTransitions.begin(failed,List.of(new SemanticQuery.ClassMembers(new SemanticQuery.Target(null,true),0)));
        var refreshes=new AtomicInteger();
        var found=resolver.resolve(new SemanticQuery.Target(null,true),slot,Kind.CLASS,false,next,
                name -> { throw new AssertionError("Context mentions are not name searches"); },
                ref -> { refreshes.incrementAndGet(); return Optional.of(ref); });
        assertThat(found.resources()).isEmpty();
        assertThat(found.unresolved().resolution()).isEqualTo(Resolution.MISSING);
        assertThat(refreshes).hasValue(0);
    }
    @Test void preparedTargetsDoNotRequireSuccessfulNumericEvidenceForContextReuse() {
        var next=SemanticContextTransitions.begin(preparedClass(a),List.of(new SemanticQuery.ClassMembers(new SemanticQuery.Target(null,true),0)));
        var found=resolver.resolve(new SemanticQuery.Target(null,true),slot,Kind.CLASS,false,next,
                name -> { throw new AssertionError("Context mentions are not name searches"); },Optional::of);
        assertThat(found.resources()).containsExactly(a);
        assertThat(found.unresolved()).isNull();
    }
    @Test void aChosenTargetWithoutAReadCanBeReferencedButUnselectedCandidatesCannot() {
        var state=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0)));
        state=SemanticContextTransitions.waitForSelection(state,7,slot,List.of(new Choice("a",a),new Choice("b",b)),java.time.Instant.MAX);
        var unresolved=SemanticContextTransitions.begin(state,List.of(new SemanticQuery.ClassMembers(new SemanticQuery.Target(null,true),0)));
        var missing=resolver.resolve(new SemanticQuery.Target(null,true),slot,Kind.CLASS,false,unresolved,name -> new Matches(List.of(),true),Optional::of);
        assertThat(missing.unresolved().resolution()).isEqualTo(Resolution.MISSING);
        var chosen=SemanticContextTransitions.choose(state,7,state.contextVersion(),"b",java.time.Instant.now()).orElseThrow();
        var next=SemanticContextTransitions.begin(chosen,List.of(new SemanticQuery.ClassMembers(new SemanticQuery.Target(null,true),0)));
        var found=resolver.resolve(new SemanticQuery.Target(null,true),slot,Kind.CLASS,false,next,name -> new Matches(List.of(),true),Optional::of);
        assertThat(found.resources()).containsExactly(b);
        var denied=resolver.resolve(new SemanticQuery.Target(null,true),slot,Kind.CLASS,false,next,name -> new Matches(List.of(),true),ref -> Optional.empty());
        assertThat(denied.unresolved().resolution()).isEqualTo(Resolution.LIMITED);
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(strings={"wrong_kind","too_many"})
    void aLookupCannotOverrideTheRequestedKindOrCandidateLimit(String invalid) {
        var values=invalid.equals("wrong_kind")?List.of(new Resource(Kind.STUDENT,301,"student",List.of())):manyClasses();
        var found=resolver.resolve(new SemanticQuery.Target("class",false),slot,Kind.CLASS,false,SemanticConversationState.empty(0),
                name -> new Matches(values,true),ref -> {throw new AssertionError("Named lookup must not refresh context");});
        assertThat(found.resources()).isEmpty();assertThat(found.unresolved().resolution()).isEqualTo(Resolution.LIMITED);
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(strings={"original_kind","refreshed_kind","refreshed_id"})
    void refreshCannotReplaceTheCanonicalKindOrIdentity(String invalid) {
        var original=invalid.equals("original_kind")?new Resource(Kind.STUDENT,301,"student",List.of()):a;
        var current=invalid.equals("refreshed_kind")?new Resource(Kind.STUDENT,301,"student",List.of()):new Resource(Kind.CLASS,999,"other",List.of());
        var calls=new AtomicInteger();
        var found=resolver.resolve(null,slot,Kind.CLASS,false,referenceState(List.of(new Binding(slot,original)),List.of()),
                name -> {throw new AssertionError("Selected references are not searched by name");},
                ref -> {calls.incrementAndGet();return Optional.of(current);});
        assertThat(found.resources()).isEmpty();assertThat(found.unresolved().resolution()).isEqualTo(Resolution.LIMITED);
        assertThat(calls).hasValue(invalid.equals("original_kind")?0:1);
    }
    @Test void revokingOneGroupMemberCannotSilentlyNarrowTheOriginalGroup() {
        var refs=List.of(new Binding(new PendingSlot(0,Slot.CLASSES,0),a),new Binding(new PendingSlot(0,Slot.CLASSES,1),b));
        var found=resolver.resolve(new SemanticQuery.Target(null,true),new PendingSlot(0,Slot.CLASSES,0),Kind.CLASS,true,referenceState(List.of(),refs),
                name -> {throw new AssertionError("Context is not a new name search");},ref -> ref.id()==a.id()?Optional.of(ref):Optional.empty());
        assertThat(found.resources()).isEmpty();assertThat(found.unresolved().resolution()).isEqualTo(Resolution.LIMITED);
    }
    @Test void aGroupMentionCannotMergeReferencesFromIndependentPriorTasks() {
        var refs=List.of(new Binding(new PendingSlot(0,Slot.CLASS,0),a),new Binding(new PendingSlot(1,Slot.CLASS,0),b));
        var found=resolver.resolve(new SemanticQuery.Target(null,true),new PendingSlot(0,Slot.CLASSES,0),Kind.CLASS,true,referenceState(List.of(),refs),
                name -> {throw new AssertionError("Context is not a new name search");},ref -> {throw new AssertionError("Ambiguous groups must not be refreshed");});
        assertThat(found.resources()).isEmpty();assertThat(found.unresolved().resolution()).isEqualTo(Resolution.MISSING);
    }
    @Test void oversizedContextCannotPublishMoreThanTheSafeCandidateLimit() {
        var refs=new java.util.ArrayList<Binding>();int ordinal=0;
        for (var resource:manyClasses()) refs.add(new Binding(new PendingSlot(0,Slot.CLASSES,ordinal++),resource));
        var found=resolver.resolve(new SemanticQuery.Target(null,true),slot,Kind.CLASS,false,referenceState(List.of(),refs),
                name -> {throw new AssertionError("Context is not a new name search");},Optional::of);
        assertThat(found.resources()).isEmpty();assertThat(found.unresolved().resolution()).isEqualTo(Resolution.LIMITED);
    }
    @Test void contextDeduplicatesCanonicalReferencesAndSeparatesKindsBeforeRefresh() {
        var refs=List.of(new Binding(new PendingSlot(0,Slot.CLASSES,0),a),new Binding(new PendingSlot(0,Slot.CLASSES,1),a),
                new Binding(new PendingSlot(0,Slot.STUDENT,0),new Resource(Kind.STUDENT,999,"student",List.of())));
        var calls=new AtomicInteger();
        var found=resolver.resolve(new SemanticQuery.Target(null,true),new PendingSlot(0,Slot.CLASSES,0),Kind.CLASS,true,referenceState(List.of(),refs),
                name -> {throw new AssertionError("Context is not a new name search");},ref -> {calls.incrementAndGet();return Optional.of(ref);});
        assertThat(found.resources()).containsExactly(a);assertThat(calls).hasValue(1);assertThat(found.unresolved()).isNull();
    }
    private List<Resource> manyClasses() {
        return java.util.stream.IntStream.range(0,21).mapToObj(i -> new Resource(Kind.CLASS,400+i,"class-"+i,List.of())).toList();
    }
    private SemanticConversationState referenceState(List<Binding> selected,List<Binding> references) {
        return new SemanticConversationState(2,0,Phase.IDLE,null,List.of(),selected,List.of(),null,null,List.of(),List.of(),
                references.isEmpty()?ReferenceTask.empty():new ReferenceTask(UUID.randomUUID(),references),com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope.CURRENT);
    }
    private SemanticConversationState preparedClass(Resource resource) {
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target(resource.label(),false),0);
        var state=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query));
        var plan=new ResolvedPlan(UUID.randomUUID(),0,query,List.of(new Binding(slot,resource)),"class_members",new AuthorizationStamp(7,41,"OWNER",List.of()));
        return SemanticContextTransitions.resolved(state,List.of(plan));
    }
}
