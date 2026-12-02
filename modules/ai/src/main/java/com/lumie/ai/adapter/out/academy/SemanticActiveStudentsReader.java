package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.student.api.StudentService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class SemanticActiveStudentsReader implements SemanticDomainReader {
    private final StudentService students;
    @Override public Set<Class<? extends SemanticQuery>> queryTypes() {
        return Set.of(SemanticQuery.ActiveCount.class);
    }
    @Override public Class<? extends Values> valueType(SemanticQuery query) { return Count.class; }
    @Override public boolean authorizeReference(SemanticQuery query,CanonicalReference target,AccessScope scope) { return false; }
    @Override public Material prepare(SemanticQuery query,int taskIndex,AccessScope scope,SemanticConversationState state) {
        if (!supports(query)) throw new AiException(AiErrorCode.INVALID_TOOL);
        return Material.ready("active_students",List.of());
    }
    @Override public boolean authorizeCanonical(SemanticQuery query,String population,List<CanonicalReference> references,AccessScope currentScope) {
        return supports(query) && references.isEmpty() && "active_students".equals(population)
                && List.of("OWNER","MANAGER","INSTRUCTOR").contains(currentScope.role());
    }
    @Override public Result read(ResolvedPlan plan,AccessScope scope) {
        if (!authorize(plan,scope)) throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        long count="INSTRUCTOR".equals(scope.role()) ? scope.studentIds().size()
                : students.countActiveStudents(TenantContextHolder.getRequiredTenant());
        return new Result(plan.query().metric(),plan.query(),plan.population(),plan.resources(),new Count(count),scope,Instant.now(),scope.complete());
    }
    @Override public String render(Result result) {
        if (!(result.query() instanceof SemanticQuery.ActiveCount) || !(result.values() instanceof Count value)) {
            throw new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH);
        }
        String population="INSTRUCTOR".equals(result.authorization().role()) ? "현재 담당 활성 학생" : "활성 학생";
        return (result.complete() ? "" : "확인된 범위에서 ")+population+"은 "+value.count()+"명입니다.";
    }
}
