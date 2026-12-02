package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.tenant.TenantContextHolder;
import java.util.List;
import java.util.ArrayList;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SemanticClassTargets {
    private final ClassService classes;
    private final SemanticReferenceResolver resolver;
    public SemanticReferenceResolver.Resolved resolve(SemanticQuery.Target mention,PendingSlot slot,boolean group,SemanticConversationState state,AccessScope scope) {
        String slug=TenantContextHolder.getRequiredTenant();
        return resolver.resolve(mention,slot,Kind.CLASS,group,state,name -> {
            var matches=classes.findExactAssistantClasses(slug,name,scope.role().equals("INSTRUCTOR")?scope.classIds():null);
            var resources=matches.classes().stream().map(row -> {
                var info=new ArrayList<String>();
                if (row.teacherName()!=null && !row.teacherName().isBlank()) info.add("담당: "+row.teacherName());
                if (row.createdAt()!=null && !row.createdAt().isBlank()) info.add("생성: "+row.createdAt());
                return new Resource(Kind.CLASS,row.id(),row.name(),info);
            }).toList();
            return new SemanticReferenceResolver.Matches(resources,matches.totalCount()<=20 && matches.complete());
        },ref -> currentClass(ref.id(),scope).map(row ->
                new Resource(Kind.CLASS,row.id(),row.name(),row.createdAt()==null || row.createdAt().isBlank()?List.of():List.of("생성: "+row.createdAt()))));
    }

    public boolean authorizeClassId(long classId,AccessScope scope) {
        return currentClass(classId,scope).isPresent();
    }
    private Optional<ClassService.ClassData> currentClass(long classId,AccessScope scope) {
        if (!allowed(scope,classId)) return Optional.empty();
        return classes.getAssistantClass(TenantContextHolder.getRequiredTenant(),classId)
                .filter(row -> Long.valueOf(classId).equals(row.id()) && Long.valueOf(scope.tenantId()).equals(row.tenantId()));
    }
    private boolean allowed(AccessScope scope,long classId) {
        return scope.role().equals("OWNER") || scope.role().equals("MANAGER")
                || (scope.role().equals("INSTRUCTOR") && scope.classIds().contains(classId));
    }
}
