package com.lumie.classroom.api;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ClassService {

    Optional<ClassData> getClass(String tenantSlug, Long classId);

    /** Bounded class IDs and names currently assigned to this Staff ID in the current tenant. */
    List<AssignedClass> findAssistantClassesByTeacherId(long teacherId, int limit);

    /** Up to two exact-name matches in the current tenant, with null for an unassigned match. */
    List<Long> findCurrentTeacherIdsByExactClassName(String name);

    /** Bounded ordered class IDs assigned to an authorized Staff ID in the current tenant. */
    List<Long> findAssistantAssignedClassIds(long teacherId, int limit);

    record AssignedClass(Long id, String name) {}

    ClassListData getClassesByTeacher(String tenantSlug, Long teacherId, int page, int size);

    ClassListData getClassesByStudent(String tenantSlug, Long studentId, int page, int size);

    ClassListData getAllClasses(String tenantSlug, int page, int size);

    /** Exact-name resolution; null scope is academy-wide, an empty scope permits no classes. */
    AssistantClassMatches findExactAssistantClasses(String tenantSlug,String name,List<Long> allowedClassIds);

    record AssistantClassMatch(Long id,String name,String teacherName,String createdAt) {}
    record AssistantClassMatches(List<AssistantClassMatch> classes,long totalCount) {
        public AssistantClassMatches { classes=List.copyOf(classes); }
        /** Whether the returned class catalog accounts for every reported match. */
        public boolean complete() { return classes.size()==totalCount; }
    }
    Optional<ClassData> getAssistantClass(String tenantSlug, Long classId);

    long countAssistantCurrentStudents(String tenantSlug, List<Long> classIds);

    /** Class-owned current/withdrawn status for one student across the supplied target classes. */
    MembershipState assistantMembershipState(long studentId, List<Long> targetClassIds);

    enum MembershipState { CURRENT, WITHDRAWN, NO_CURRENT_MEMBERSHIP }

    CurrentStudentCohort getAssistantCurrentCohort(String tenantSlug,List<Long> classIds,List<Long> visibleStudentIds);
    record CurrentStudentCohort(List<Long> studentIds,long totalCount) {
        public CurrentStudentCohort { studentIds=List.copyOf(studentIds); }
    }

    List<Long> getEnrolledStudentIds(String tenantSlug, Long classId);

    List<Long> getEnrolledStudentIds(String tenantSlug, Long tenantId, Long classId);

    /** Distinct candidate IDs having a current enrollment anywhere in the current tenant. */
    List<Long> findCurrentlyEnrolledCandidates(List<Long> candidateStudentIds);

    List<Long> getActiveEnrolledStudentIds(String tenantSlug, Long tenantId);

    /** Ordered, bounded class names for current enrollments of this student in the current tenant. */
    List<AssistantClassName> assistantClassNames(List<Long> classIds);
    record AssistantClassName(Long id, String name) {}

    List<String> findCurrentClassNamesByStudentId(long studentId, int limit);

    List<EnrolledClassData> getEnrolledClassesForStudents(String tenantSlug, Collection<Long> studentIds);

    boolean isStudentEnrolledInClass(String tenantSlug, Long studentId, Long classId);

    boolean hasActiveEnrollment(String tenantSlug, Long studentId);

    void dropActiveEnrollmentsForStudent(String tenantSlug, Long studentId);

    void replaceStudentEnrollments(String tenantSlug, Long studentId, Collection<Long> classIds);

    boolean hasAssignedClasses(String tenantSlug, Long staffId);

    record EnrolledClassData(Long classId, String className, Long studentId) {}

    record ClassData(
            Long id,
            String name,
            Long tenantId,
            Long teacherId,
            String createdAt,
            String updatedAt
    ) {}

    record ClassListData(
            List<ClassData> classes,
            long totalCount,
            int page,
            int size
    ) {}
}
