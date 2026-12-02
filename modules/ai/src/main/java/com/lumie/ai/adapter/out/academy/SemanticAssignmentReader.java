package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.service.SemanticReferenceResolver;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.student.api.StudentService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class SemanticAssignmentReader implements SemanticDomainReader {
    private final AssignmentService assignments;
    private final StudentService students;
    private final SemanticReferenceResolver resolver;
    @Override public Set<Class<? extends SemanticQuery>> queryTypes() {
        return Set.of(SemanticQuery.FindAssignment.class, SemanticQuery.SubmissionStatistics.class);
    }
    @Override public Class<? extends Values> valueType(SemanticQuery query) { return query instanceof SemanticQuery.FindAssignment?Identified.class:SubmissionStats.class; }
    @Override public Material prepare(SemanticQuery query,int index,AccessScope scope,SemanticConversationState state) {
        if (!supports(query)) throw new AiException(AiErrorCode.INVALID_TOOL);
        var mention=query instanceof SemanticQuery.FindAssignment find?find.assignment():((SemanticQuery.SubmissionStatistics)query).assignment();
        var slot=new PendingSlot(index,Slot.ASSIGNMENT,0);
        String slug=TenantContextHolder.getRequiredTenant();
        var found=resolver.resolve(mention,slot,Kind.ASSIGNMENT,false,state,name -> {
            var matches=assignments.findExactChatbotAssignments(slug,name,classScope(scope),studentScope(scope));
            return new SemanticReferenceResolver.Matches(matches.assignments().stream().map(this::resource).toList(),
                    matches.complete() && matches.totalCount()<=20 && matches.totalCount()==matches.assignments().size());
        },ref -> assignments.getChatbotAssignment(slug,ref.id(),classScope(scope),studentScope(scope)).map(this::resource));
        return found.unresolved()!=null?found.unresolved():Material.ready(query instanceof SemanticQuery.FindAssignment?"assignment_identity":"assignment_recipients",
                found.resources().stream().map(ref -> new Binding(slot,ref)).toList());
    }
    private List<Long> classScope(AccessScope scope) { return scope.role().equals("INSTRUCTOR")?scope.classIds():null; }
    private List<Long> studentScope(AccessScope scope) { return scope.role().equals("INSTRUCTOR")?scope.studentIds():null; }
    private Resource resource(AssignmentService.ChatbotAssignmentDescriptor descriptor) {
        var labels=new ArrayList<String>();
        if (descriptor.dueDate()!=null) labels.add("마감: "+descriptor.dueDate());
        if (descriptor.createdAt()!=null) labels.add("등록: "+descriptor.createdAt());
        return new Resource(Kind.ASSIGNMENT,descriptor.id(),descriptor.name(),labels);
    }
    @Override public boolean authorizeCanonical(SemanticQuery query,String population,List<CanonicalReference> references,AccessScope scope) {
        String expected=query instanceof SemanticQuery.FindAssignment?"assignment_identity":"assignment_recipients";
        return supports(query) && expected.equals(population) && !references.isEmpty()
                && references.stream().allMatch(ref -> authorizeReference(query,ref,scope));
    }
    @Override public boolean authorizeReference(SemanticQuery query,CanonicalReference target,AccessScope scope) {
        return supports(query) && target.kind()==Kind.ASSIGNMENT && currentAssignment(target.id(),scope).isPresent();
    }
    private java.util.Optional<AssignmentService.ChatbotAssignmentDescriptor> currentAssignment(long id,AccessScope scope) {
        return assignments.getChatbotAssignment(TenantContextHolder.getRequiredTenant(),id,classScope(scope),studentScope(scope))
                .filter(assignment -> Long.valueOf(id).equals(assignment.id()));
    }
    @Override public Result read(ResolvedPlan plan,AccessScope scope) {
        if (!authorize(plan,scope)) throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        long id=plan.resources().getFirst().resource().id();
        String slug=TenantContextHolder.getRequiredTenant();
        if (plan.query() instanceof SemanticQuery.FindAssignment) {
            var descriptor=currentAssignment(id,scope).orElseThrow(() -> new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED));
            return new Result(plan.query().metric(),plan.query(),plan.population(),plan.resources(),new Identified(descriptor.name(),"ASSIGNMENT",resource(descriptor).disambiguators()),
                    new AccessScope(scope.tenantId(),scope.actorId(),scope.role(),List.of(),List.of(),true),Instant.now(),true);
        }
        var query=(SemanticQuery.SubmissionStatistics)plan.query();
        var summary=assignments.getChatbotSubmissionSummary(slug,id,studentScope(scope));
        if (summary.recipientCount()!=summary.recipientStudentIds().size() || summary.recipientStudentIds().stream().distinct().count()!=summary.recipientCount()
                || !summary.recipientStudentIds().containsAll(summary.unsubmittedStudentIds())
                || summary.unsubmittedStudentIds().stream().distinct().count()!=summary.recipientCount()-summary.submittedCount()
                || (studentScope(scope)!=null && !scope.studentIds().containsAll(summary.recipientStudentIds()))) throw mismatch();
        List<StudentRow> unsubmitted=List.of();
        if (Boolean.TRUE.equals(query.includeUnsubmitted()) && !summary.unsubmittedStudentIds().isEmpty()) {
            var rows=students.getStudentsByIds(slug,summary.unsubmittedStudentIds()).students();
            if (rows.stream().anyMatch(row -> !summary.unsubmittedStudentIds().contains(row.id())) || rows.stream().map(StudentService.StudentData::id).distinct().count()!=rows.size()) throw mismatch();
            Map<Long,StudentService.StudentData> byId=rows.stream().collect(java.util.stream.Collectors.toMap(StudentService.StudentData::id,row -> row));
            unsubmitted=summary.unsubmittedStudentIds().stream().map(subject -> {
                var row=byId.get(subject);
                return new StudentRow(subject,row==null?null:row.studentName(),row!=null && row.isActive());
            }).toList();
        }
        var values=new SubmissionStats(summary.recipientCount(),summary.submittedCount(),summary.percentage(),unsubmitted);
        var applied=new AccessScope(scope.tenantId(),scope.actorId(),scope.role(),List.of(),summary.recipientStudentIds(),scope.complete());
        return new Result(query.metric(),query,plan.population(),plan.resources(),values,applied,Instant.now(),scope.complete());
    }
    @Override public String render(Result result) {
        if (result.query() instanceof SemanticQuery.FindAssignment && result.values() instanceof Identified identified) return "확인한 과제: "+identified.name()+" · "+String.join(" · ",identified.details());
        if (!(result.query() instanceof SemanticQuery.SubmissionStatistics query) || !(result.values() instanceof SubmissionStats value)) throw mismatch();
        String name=result.resources().getFirst().resource().label();
        String text=(result.complete()?"":"확인된 범위에서 ")+(result.authorization().role().equals("INSTRUCTOR")?"현재 허용된 학생 중 원래 과제 대상 기준 · ":"원래 과제 대상 기준 · ")
                +name+" · 제출 "+value.submittedCount()+"/"+value.recipientCount()+"명 · 제출률 "+(value.percentage()==null?"산출 불가":String.format(java.util.Locale.ROOT,"%.1f%%",value.percentage()));
        if (Boolean.TRUE.equals(query.includeUnsubmitted())) text+=" · 미제출 "+(value.recipientCount()-value.submittedCount())+"명"
                +(value.unsubmitted().isEmpty()?"":": "+value.unsubmitted().stream().map(row -> row.studentName()==null?"이름 확인 불가":row.studentName()).collect(java.util.stream.Collectors.joining(", ")));
        return text;
    }
    private static AiException mismatch() { return new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH); }
}
