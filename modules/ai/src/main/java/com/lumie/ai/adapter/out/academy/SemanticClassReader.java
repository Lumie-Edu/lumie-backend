package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.student.api.StudentService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.time.Instant;

@Component
public class SemanticClassReader implements SemanticDomainReader {
    private final ClassService classes;
    private final AuthService accounts;
    private final StudentService students;
    private final com.lumie.ai.application.service.SemanticClassTargets targets;
    private final int pageSize;
    public SemanticClassReader(ClassService classes,StudentService students,AuthService accounts,com.lumie.ai.application.service.SemanticClassTargets targets,
            @Value("${lumie.ai.academy-assistant.page-size:50}") int pageSize) {
        if (pageSize<1 || pageSize>50) throw new IllegalArgumentException("Invalid assistant page size");
        this.classes=classes;this.students=students;this.accounts=accounts;this.targets=targets;this.pageSize=pageSize;
    }
    @Override public boolean supports(SemanticQuery query) { return query instanceof SemanticQuery.ClassMembers || query instanceof SemanticQuery.DistinctStudents; }
    @Override
    public Class<? extends Values> valueType(SemanticQuery query) {
        return query instanceof SemanticQuery.ClassMembers members && !members.countOnly()
                ? Students.class : Count.class;
    }
    @Override public Material prepare(SemanticQuery query,int taskIndex,AccessScope scope,SemanticConversationState state) {
        if (!supports(query)) throw new AiException(AiErrorCode.INVALID_TOOL);
        var refs=new ArrayList<Binding>();
        if (query instanceof SemanticQuery.ClassMembers members) {
            var slot=new PendingSlot(taskIndex,Slot.CLASS,0);
            var found=targets.resolve(members.classTarget(),slot,false,state,scope);
            if (found.unresolved()!=null) return found.unresolved();
            found.resources().forEach(ref -> refs.add(new Binding(slot,ref)));
            return Material.ready("current_class_members",refs);
        }
        var union=(SemanticQuery.DistinctStudents)query;
        if (union.classes().isEmpty()) return Material.missing(new PendingSlot(taskIndex,Slot.CLASSES,0));
        for (int ordinal=0;ordinal<union.classes().size();ordinal++) {
            var slot=new PendingSlot(taskIndex,Slot.CLASSES,ordinal);
            var found=targets.resolve(union.classes().get(ordinal),slot,true,state,scope);
            if (found.unresolved()!=null) return found.unresolved();
            found.resources().forEach(ref -> refs.add(new Binding(slot,ref)));
        }
        return Material.ready("class_union",refs);
    }
    @Override public boolean authorizeCanonical(SemanticQuery query,String population,List<CanonicalReference> references,AccessScope scope) {
        if (!supports(query) || references.isEmpty()) return false;
        String expected=query instanceof SemanticQuery.ClassMembers ? "current_class_members" : "class_union";
        return expected.equals(population) && references.stream().allMatch(ref -> authorizeReference(query,ref,scope));
    }
    @Override public boolean authorizeReference(SemanticQuery query,CanonicalReference target,AccessScope scope) {
        return supports(query) && target.kind()==Kind.CLASS && targets.authorizeClassId(target.id(),scope);
    }
    @Override public Result read(ResolvedPlan plan,AccessScope scope) {
        if (!authorize(plan,scope)) throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        var ids=plan.resources().stream().map(ref -> ref.resource().id()).distinct().sorted().toList();
        String tenant = TenantContextHolder.getRequiredTenant();
        boolean instructor = scope.role().equals("INSTRUCTOR");
        boolean countOnly = plan.query() instanceof SemanticQuery.ClassMembers members && members.countOnly();
        if (countOnly && !instructor) {
            var access = new AccessScope(scope.tenantId(), scope.actorId(), scope.role(), ids, List.of(), true);
            var count = classes.countAssistantCurrentStudents(tenant, ids);
            return new Result(plan.query().metric(), plan.query(), plan.population(), plan.resources(),
                    new Count(count), access, Instant.now(), true);
        }
        var cohort = classes.getAssistantCurrentCohort(tenant, ids, instructor ? scope.studentIds() : null);
        if (cohort.totalCount()!=cohort.studentIds().size() || cohort.studentIds().stream().distinct().count()!=cohort.totalCount()) throw mismatch();
        var applied=new AccessScope(scope.tenantId(),scope.actorId(),scope.role(),ids,cohort.studentIds(),true);
        if (plan.query() instanceof SemanticQuery.DistinctStudents || countOnly) {
            return new Result(plan.query().metric(),plan.query(),plan.population(),plan.resources(),new Count(cohort.totalCount()),applied,Instant.now(),true);
        }
        var query=(SemanticQuery.ClassMembers)plan.query();
        var ordered=cohort.studentIds().stream().sorted().toList();
        int start=Math.min(query.page()*pageSize,ordered.size());
        int end=Math.min(4*pageSize,ordered.size());
        var requested=ordered.subList(start,end);
        var rows = namesForMembers(requested);
        boolean more=end<ordered.size();
        int last=rows.isEmpty()?query.page():(end-1)/pageSize;
        var values=new Students(rows,cohort.totalCount(),query.page(),last,pageSize,more,more && last==3);
        return new Result(plan.query().metric(),plan.query(),plan.population(),plan.resources(),values,applied,Instant.now(),!more);
    }
    private List<StudentRow> namesForMembers(List<Long> studentIds) {
        if (studentIds.isEmpty()) return List.of();
        var links = students.findAccountLinksByStudentIds(studentIds);
        if (links.size() != studentIds.size() || links.stream().anyMatch(link -> link.userId() == null)
                || !Set.copyOf(studentIds).equals(links.stream().map(StudentService.StudentAccountLink::studentId)
                        .collect(Collectors.toSet()))) {
            throw mismatch();
        }
        Map<Long, Long> accountIds = links.stream()
                .collect(Collectors.toMap(StudentService.StudentAccountLink::studentId, StudentService.StudentAccountLink::userId));
        var names = accounts.getUserDisplayNames(accountIds.values().stream().distinct().toList());
        return studentIds.stream().map(id -> new StudentRow(id, names.get(accountIds.get(id)), null)).toList();
    }

    @Override public String render(Result result) {
        var labels=result.resources().stream().map(Binding::resource).distinct().map(Resource::label).distinct().collect(java.util.stream.Collectors.joining(", "));
        String prefix=(result.authorization().role().equals("INSTRUCTOR")?"현재 허용된 ":"")+labels;
        if (result.query() instanceof SemanticQuery.DistinctStudents && result.values() instanceof Count count) return prefix+"의 고유 수강생은 "+count.count()+"명입니다.";
        if (result.query() instanceof SemanticQuery.ClassMembers members && members.countOnly()
                && result.values() instanceof Count count) {
            return prefix + " 현재 수강생 " + count.count() + "명";
        }
        if (!(result.query() instanceof SemanticQuery.ClassMembers) || !(result.values() instanceof Students values)) throw mismatch();
        String names=values.students().stream().map(row -> row.studentName()==null?"이름 미확인":row.studentName()).collect(java.util.stream.Collectors.joining(", "));
        String text=prefix+" 현재 수강생 "+values.students().size()+"명"+(names.isEmpty()?"":": "+names);
        if (values.truncated()) text+=" · 전체 "+values.totalCount()+"명 중 일부이며 안전 조회 한도에 도달했습니다. 조회 조건을 좁혀 다시 요청해 주세요.";
        return text;
    }
    private static AiException mismatch() { return new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH); }
}
