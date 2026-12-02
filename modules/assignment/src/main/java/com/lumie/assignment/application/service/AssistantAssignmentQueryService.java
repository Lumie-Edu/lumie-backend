package com.lumie.assignment.application.service;

import com.lumie.assignment.api.AssignmentService.*;
import com.lumie.assignment.application.port.out.AssignmentPersistencePort;
import com.lumie.assignment.application.port.out.AssignmentAudienceReadPort;
import com.lumie.assignment.application.port.out.AssignmentRecipientPersistencePort;
import com.lumie.exam.api.ExamService;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.lumie.assignment.domain.entity.Assignment;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.exception.CommonErrorCode;
import java.util.Comparator;

/** Read-only metadata projection; does not invoke the public lifecycle-mutating query. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly=true)
public class AssistantAssignmentQueryService {
    private final AssignmentPersistencePort assignments;
    private final AssignmentAudienceReadPort audience;
    private final AssignmentRecipientPersistencePort recipients;
    private final ExamService exams;
    public AssistantAssignmentMatches findExact(String name,List<Long> allowedClassIds,List<Long> visibleStudentIds) {
        if (name==null || name.isBlank() || name.length()>200) throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        if (noScope(allowedClassIds,visibleStudentIds)) return new AssistantAssignmentMatches(List.of(),0,true);
        var matched=exams.findExactAssistantAssignmentExams(TenantContextHolder.getRequiredTenant(),name.strip());
        if (matched.totalCount()>21 || matched.exams().size()!=matched.totalCount()) return new AssistantAssignmentMatches(List.of(),0,false);
        if (matched.exams().isEmpty()) return new AssistantAssignmentMatches(List.of(),0,true);
        var titles=matched.exams().stream().collect(java.util.stream.Collectors.toMap(ExamService.AssistantExamDescriptor::id,ExamService.AssistantExamDescriptor::name));
        var found=assignments.findByLinkedExamIdIn(List.copyOf(titles.keySet())).stream().sorted(Comparator.comparing(Assignment::getId))
                .map(row -> describe(row,allowedClassIds,visibleStudentIds,titles.get(row.getLinkedExamId()))).flatMap(Optional::stream).toList();
        return new AssistantAssignmentMatches(found,found.size(),true);
    }
    public Optional<AssistantAssignmentDescriptor> get(Long id,List<Long> allowedClassIds,List<Long> visibleStudentIds) {
        if (noScope(allowedClassIds,visibleStudentIds)) return Optional.empty();
        return assignments.findById(id).flatMap(row -> describe(row,allowedClassIds,visibleStudentIds,null));
    }
    private Optional<AssistantAssignmentDescriptor> describe(Assignment row,List<Long> allowedClasses,List<Long> visibleStudents,String knownName) {
        var targets=audience.findByAssignmentId(row.getId());
        boolean allowed=allowedClasses==null && visibleStudents==null;
        if (!allowed && allowedClasses!=null) allowed=targets.classIds().stream().anyMatch(allowedClasses::contains);
        if (!allowed && visibleStudents!=null && !visibleStudents.isEmpty()) {
            allowed=recipients.findStudentIdsByAssignmentId(row.getId()).stream().anyMatch(visibleStudents::contains);
        }
        if (!allowed) return Optional.empty();
        String name=knownName;
        if (name==null) name=exams.getAssistantAssignmentExam(TenantContextHolder.getRequiredTenant(),row.getLinkedExamId()).map(ExamService.AssistantExamDescriptor::name).orElse(null);
        if (name==null) return Optional.empty();
        return Optional.of(new AssistantAssignmentDescriptor(row.getId(),name,targets.classIds(),row.getDueDate().toString(),row.getCreatedAt()==null?null:row.getCreatedAt().toString()));
    }
    private boolean noScope(List<Long> classIds,List<Long> studentIds) {
        return classIds!=null && studentIds!=null && classIds.isEmpty() && studentIds.isEmpty();
    }
}
