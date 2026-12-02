package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.service.SemanticClassTargets;
import com.lumie.ai.application.service.SemanticReferenceResolver;
import com.lumie.classroom.api.ClassService;
import com.lumie.exam.api.ExamService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import java.util.List;
import java.util.ArrayList;
import java.time.Instant;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class SemanticExamReader implements SemanticDomainReader {
    private final ExamService exams;
    private final ClassService classes;
    private final SemanticClassTargets classTargets;
    private final SemanticReferenceResolver resolver;
    @Override public Set<Class<? extends SemanticQuery>> queryTypes() {
        return Set.of(SemanticQuery.FindExam.class, SemanticQuery.ExamStatistics.class);
    }
    @Override public Class<? extends Values> valueType(SemanticQuery query) { return query instanceof SemanticQuery.FindExam?Identified.class:ExamStats.class; }
    @Override public Material prepare(SemanticQuery query,int index,AccessScope scope,SemanticConversationState state) {
        if (!supports(query)) throw new AiException(AiErrorCode.INVALID_TOOL);
        var mention=query instanceof SemanticQuery.FindExam find?find.exam():((SemanticQuery.ExamStatistics)query).exam();
        var slot=new PendingSlot(index,Slot.EXAM,0);
        String slug=TenantContextHolder.getRequiredTenant();
        var found=resolver.resolve(mention,slot,Kind.EXAM,false,state,name -> {
            var matches=exams.findExactChatbotExams(slug,name,permissions(scope));
            return new SemanticReferenceResolver.Matches(matches.exams().stream().map(this::resource).toList(),
                    matches.totalCount()<=20 && matches.totalCount()==matches.exams().size());
        },ref -> exams.getChatbotExam(slug,ref.id(),permissions(scope)).map(this::resource));
        if (found.unresolved()!=null) {
            // Restricted search cannot distinguish an absent exam from one outside visibility.
            // Keep that distinction private and report the scope boundary without a broader lookup.
            if (scope.role().equals("INSTRUCTOR") && found.unresolved().resolution()==Resolution.NOT_FOUND) {
                return Material.limited(slot);
            }
            return found.unresolved();
        }
        var refs=new ArrayList<Binding>();
        found.resources().forEach(ref -> refs.add(new Binding(slot,ref)));
        if (query instanceof SemanticQuery.ExamStatistics statistics) {
            for (int ordinal=0;ordinal<statistics.classScope().size();ordinal++) {
                var classSlot=new PendingSlot(index,Slot.CLASS_SCOPE,ordinal);
                var resolved=classTargets.resolve(statistics.classScope().get(ordinal),classSlot,true,state,scope);
                if (resolved.unresolved()!=null) return resolved.unresolved();
                resolved.resources().forEach(ref -> refs.add(new Binding(classSlot,ref)));
            }
        }
        return Material.ready(query instanceof SemanticQuery.FindExam?"exam_identity":"official_exam_results",refs);
    }
    private Resource resource(ExamService.ChatbotExamDescriptor descriptor) {
        var labels=new ArrayList<String>();
        if (descriptor.createdAt()!=null) labels.add("등록: "+descriptor.createdAt());
        if (descriptor.category()!=null) labels.add(descriptor.category());
        return new Resource(Kind.EXAM,descriptor.id(),descriptor.name(),labels);
    }
    private List<Long> permissions(AccessScope scope) { return scope.role().equals("INSTRUCTOR")?scope.studentIds():null; }
    @Override public boolean authorizeCanonical(SemanticQuery query,String population,List<CanonicalReference> references,AccessScope scope) {
        if (!supports(query) || references.stream().noneMatch(ref -> ref.kind()==Kind.EXAM)) return false;
        String expected=query instanceof SemanticQuery.FindExam?"exam_identity":"official_exam_results";
        return expected.equals(population) && references.stream().allMatch(ref -> authorizeReference(query,ref,scope));
    }
    @Override public boolean authorizeReference(SemanticQuery query,CanonicalReference target,AccessScope scope) {
        if (!supports(query)) return false;
        if (target.kind()==Kind.CLASS) return query instanceof SemanticQuery.ExamStatistics && classTargets.authorizeClassId(target.id(),scope);
        return target.kind()==Kind.EXAM && currentExam(target.id(),scope).isPresent();
    }
    private java.util.Optional<ExamService.ChatbotExamDescriptor> currentExam(long id,AccessScope scope) {
        return exams.getChatbotExam(TenantContextHolder.getRequiredTenant(),id,permissions(scope))
                .filter(exam -> Long.valueOf(id).equals(exam.id()));
    }
    @Override public Result read(ResolvedPlan plan,AccessScope scope) {
        if (!authorize(plan,scope)) throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        long examId=plan.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.EXAM).findFirst().orElseThrow().id();
        String slug=TenantContextHolder.getRequiredTenant();
        if (plan.query() instanceof SemanticQuery.FindExam) {
            var descriptor=currentExam(examId,scope).orElseThrow(() -> new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED));
            var value=new Identified(descriptor.name(),descriptor.category(),resource(descriptor).disambiguators());
            return new Result(plan.query().metric(),plan.query(),plan.population(),plan.resources(),value,
                    new AccessScope(scope.tenantId(),scope.actorId(),scope.role(),List.of(),List.of(),true),Instant.now(),true);
        }
        var query=(SemanticQuery.ExamStatistics)plan.query();
        var classIds=plan.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.CLASS).map(Resource::id).distinct().sorted().toList();
        List<Long> cohort=classIds.isEmpty()?permissions(scope):classes.getChatbotCurrentCohort(slug,classIds,permissions(scope)).studentIds();
        Integer below=query.scorePredicate()==null?null:query.scorePredicate().value();
        var aggregate=exams.summarizeChatbotExam(slug,examId,cohort,below);
        if (aggregate.examId()!=examId || aggregate.studentIds().stream().distinct().count()!=aggregate.studentIds().size()
                || (cohort!=null && !cohort.containsAll(aggregate.studentIds()))) throw mismatch();
        var values=new ExamStats(aggregate.resultCount(),aggregate.averageScore(),aggregate.scoreBands().stream()
                .map(row -> new ScoreBand(row.range(),row.count(),row.percentage())).toList());
        var applied=new AccessScope(scope.tenantId(),scope.actorId(),scope.role(),classIds,aggregate.studentIds(),true);
        return new Result(query.metric(),query,plan.population(),plan.resources(),values,applied,Instant.parse(aggregate.asOf()),true);
    }
    @Override public String render(Result result) {
        if (result.query() instanceof SemanticQuery.FindExam && result.values() instanceof Identified value) {
            return "확인한 시험: "+value.name()+(value.details().isEmpty()?"":" · "+String.join(" · ",value.details()));
        }
        if (!(result.query() instanceof SemanticQuery.ExamStatistics query) || !(result.values() instanceof ExamStats value)) throw mismatch();
        String exam=result.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.EXAM).findFirst().orElseThrow().label();
        String classNames=result.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.CLASS).map(Resource::label).distinct().collect(java.util.stream.Collectors.joining(", "));
        String text=(result.authorization().role().equals("INSTRUCTOR")?"현재 허용된 학생 기준 · ":"")+exam+(classNames.isEmpty()?"":" · "+classNames);
        if (query.scorePredicate()!=null) text+=" · "+query.scorePredicate().value()+"점 미만";
        text+=" · 응시 "+value.resultCount()+"명 · 평균 "+(value.averageScore()==null?"산출 불가":String.format(java.util.Locale.ROOT,"%.2f점",value.averageScore()));
        if (!value.scoreBands().isEmpty()) text+=" · 공식 성적대 "+value.scoreBands().stream().map(row -> row.range()+": "+row.count()+"명").collect(java.util.stream.Collectors.joining(", "));
        return text;
    }
    private static AiException mismatch() { return new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH); }
}
