package com.lumie.student.api;

import java.util.List;
import java.util.Optional;

/**
 * In-process internal API exposed by student-svc and consumed by other services
 * (e.g. exam-svc) for cross-module student lookups within the monolith.
 */
public interface StudentService {

    Optional<StudentData> getStudent(String tenantSlug, Long studentId);

    StudentListData getStudentsByIds(String tenantSlug, List<Long> studentIds);

    Optional<StudentData> getStudentByPhone(String tenantSlug, String phone);

    StudentListData getStudentsByUserIds(String tenantSlug, List<Long> userIds);

    ValidateStudentResult validateStudent(String tenantSlug, Long studentId);

    List<Long> searchUserIds(String tenantSlug, String keyword);

    long countActiveStudents(String tenantSlug);

    AssistantStudentListData listActiveStudents(String tenantSlug, int page, int size);

    record StudentData(
            Long id,
            Long userId,
            String studentName,
            String studentPhone,
            String parentPhone,
            boolean isActive,
            String createdAt,
            String updatedAt
    ) {
        public StudentData(Long id, Long userId, String studentName, String studentPhone,
                           boolean isActive, String createdAt, String updatedAt) {
            this(id, userId, studentName, studentPhone, null, isActive, createdAt, updatedAt);
        }
    }

    record StudentListData(
            List<StudentData> students,
            long totalCount,
            int page,
            int size
    ) {}

    record ValidateStudentResult(
            boolean valid,
            String message,
            Long studentId
    ) {}

    record AssistantStudentData(Long id, String studentName, boolean isActive) {}

    record AssistantStudentListData(List<AssistantStudentData> students, long totalCount,
                                    int page, int size, boolean hasMore) {}

}
