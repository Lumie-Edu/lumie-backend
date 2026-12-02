package com.lumie.ai.application.port.out;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticConversationState.Binding;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import java.util.Set;

/** In-process capability adapter. A reader must explicitly implement authorization and rendering. */
public interface SemanticDomainReader {
    Set<Class<? extends SemanticQuery>> queryTypes();

    default boolean supports(SemanticQuery query) {
        return query != null && queryTypes().contains(query.getClass());
    }
    Class<? extends Values> valueType(SemanticQuery query);
    Material prepare(SemanticQuery query,int taskIndex,AccessScope scope,SemanticConversationState state);
    default boolean authorize(ResolvedPlan plan,AccessScope currentScope) {
        return authorizeCanonical(plan.query(),plan.population(),plan.resources().stream()
                .map(binding -> CanonicalReference.from(binding.resource())).toList(),currentScope);
    }
    default boolean authorizeTarget(SemanticQuery query,Binding target,AccessScope currentScope) {
        return authorizeReference(query,CanonicalReference.from(target.resource()),currentScope);
    }
    /** Authorize and project once. Empty means denied; safe display redaction retains a hint. */
    default java.util.Optional<TargetHint> projectModelTarget(SemanticQuery query,Binding target,AccessScope scope) {
        if (!authorizeTarget(query,target,scope)) return java.util.Optional.empty();
        var slot=target.slot();var resource=target.resource();
        return java.util.Optional.of(new TargetHint(slot.taskIndex(),slot.slot(),slot.ordinal(),resource.label(),resource.disambiguators()));
    }
    boolean authorizeCanonical(SemanticQuery query,String population,java.util.List<CanonicalReference> references,AccessScope currentScope);
    boolean authorizeReference(SemanticQuery query,CanonicalReference reference,AccessScope currentScope);
    Result read(ResolvedPlan plan,AccessScope scope);
    String render(Result result);
}
