package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.dto.response.SemanticExecution.StaffOnLeaveNames;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/** Preserves access checks for archived answers from before the employment roster was retired. */
@Component
public class SemanticStaffOnLeaveReader implements SemanticDomainReader {
    private static final String POPULATION = "staff_employment_on_leave";
    @Override
    public Set<Class<? extends SemanticQuery>> queryTypes() {
        return Set.of(SemanticQuery.StaffOnLeave.class);
    }

    @Override
    public Class<StaffOnLeaveNames> valueType(SemanticQuery query) {
        return StaffOnLeaveNames.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        return Material.limited(null);
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population,
            List<CanonicalReference> references, AccessScope scope) {
        return supports(query) && POPULATION.equals(population) && references.isEmpty() && scope.complete()
                && ("OWNER".equals(scope.role()) || "MANAGER".equals(scope.role()));
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        return false;
    }

    @Override
    public Result read(ResolvedPlan plan, AccessScope scope) {
        throw new AiException(AiErrorCode.INVALID_TOOL);
    }

    @Override
    public String render(Result result) {
        var values = (StaffOnLeaveNames) result.values();
        if (values.names().isEmpty() && values.missingNames() == 0) return "현재 휴직 중인 직원이 없습니다.";
        var text = values.names().isEmpty() ? "휴직 직원 명단" : "휴직 직원 명단\n" + String.join("\n", values.names());
        if (values.missingNames() > 0) text += "\n이름을 확인할 수 없는 직원 " + values.missingNames() + "명이 있습니다.";
        if (values.truncated()) text += "\n조회 한도에 따라 일부 직원만 표시합니다.";
        return text;
    }
}
