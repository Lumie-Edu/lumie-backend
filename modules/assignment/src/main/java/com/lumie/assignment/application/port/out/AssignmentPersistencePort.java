package com.lumie.assignment.application.port.out;

import com.lumie.assignment.domain.entity.Assignment;
import com.lumie.assignment.domain.vo.AssignmentSearchCriteria;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;

public interface AssignmentPersistencePort {
    PageResult<Assignment> findByTargetClassId(Long classId, PageQuery pageable);
    List<Assignment> findByIdIn(Collection<Long> ids);
    List<Assignment> findByLinkedExamIdIn(Collection<Long> ids);
    List<Assignment> findActiveByTargetClassId(Long classId, Instant now);
    int closeOverdueActiveAssignments(Instant now);
    int closeOverdueActiveAssignment(Long assignmentId, Instant now);
    PageResult<Assignment> findAll(AssignmentSearchCriteria criteria, PageQuery pageable);
    Optional<Assignment> findById(Long id);
    boolean existsById(Long id);
    Assignment save(Assignment assignment);
    void delete(Assignment assignment);
    void flush();
}
