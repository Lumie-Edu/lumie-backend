package com.lumie.exam.application.service;

import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.classroom.api.ClassService.CurrentStudentCohort;
import com.lumie.common.auth.Role;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.exception.CommonErrorCode;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.ReportGenerationJob;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.ActiveStudentIdentity;
import com.lumie.student.api.StudentService.StudentAccountLink;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReportBatchAccessTest {
    private final AuthService auth = mock(AuthService.class);
    private final StaffService staff = mock(StaffService.class);
    private final ClassService classes = mock(ClassService.class);
    private final StudentService students = mock(StudentService.class);
    private final ExamResultPersistencePort results = mock(ExamResultPersistencePort.class);
    private final ReportBatchAccess access = new ReportBatchAccess(auth, staff, classes, students, results);
    private final List<Long> targets = List.of(21L, 22L);

    @BeforeEach
    void context() {
        TenantContextHolder.setTenant("test");
        TenantContextHolder.setTenantId(7L);
        UserContextHolder.setUserId(11L);
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
    }

    @Test
    void retainsOnlyRegisteredStudentsWithResultsInTheRequestedExam() {
        actor(Role.OWNER);
        when(students.findAccountLinksByStudentIds(targets)).thenReturn(List.of(new StudentAccountLink(21L, 31L)));
        denied(() -> access.requireCreation(9L, targets));
        verifyNoInteractions(results);

        when(students.findAccountLinksByStudentIds(targets)).thenReturn(List.of(
                new StudentAccountLink(21L, 31L), new StudentAccountLink(22L, 32L)));
        when(results.findReportStudentIds(9L, targets)).thenReturn(List.of(21L));
        missing(() -> access.requireCreation(9L, targets));
        when(results.findReportStudentIds(9L, targets)).thenReturn(targets);
        assertThatCode(() -> access.requireCreation(9L, List.of(21L, 21L, 22L))).doesNotThrowAnyException();
    }

    @Test
    void malformedOrStalePrincipalsCannotReadResultIds() {
        actor(Role.OWNER);
        denied(() -> access.requireCreation(9L, null));
        denied(() -> access.requireCreation(9L, List.of()));
        denied(() -> access.requireCreation(9L, Arrays.asList(21L, null)));
        when(auth.getActiveUserRole(11L)).thenReturn(Optional.of("INSTRUCTOR"));
        denied(() -> access.requireCreation(9L, targets));
        verifyNoInteractions(students, results);
    }

    @Test
    void managerRequiresAnActiveStaffProfileAndInstructorRequiresEveryStudentInTheirCohort() {
        actor(Role.MANAGER);
        denied(() -> access.requireCreation(9L, targets));
        when(staff.findActiveStaffIdByUserId("test", 11L)).thenReturn(Optional.of(8L));
        when(students.findAccountLinksByStudentIds(targets)).thenReturn(List.of(
                new StudentAccountLink(21L, 31L), new StudentAccountLink(22L, 32L)));
        when(results.findReportStudentIds(9L, targets)).thenReturn(targets);
        assertThatCode(() -> access.requireCreation(9L, targets)).doesNotThrowAnyException();

        actor(Role.INSTRUCTOR);
        when(classes.findChatbotAssignedClassIds(8L, 1001)).thenReturn(List.of(), Collections.nCopies(1001, 41L), List.of(41L));
        denied(() -> access.requireCreation(9L, targets));
        denied(() -> access.requireCreation(9L, targets));
        when(classes.getChatbotCurrentCohort("test", List.of(41L), targets))
                .thenReturn(new CurrentStudentCohort(List.of(21L), 1), new CurrentStudentCohort(targets, 2));
        denied(() -> access.requireCreation(9L, targets));
        when(students.findActiveChatbotIdentitiesByStudentIds(targets)).thenReturn(List.of(new ActiveStudentIdentity(21L, 31L)));
        denied(() -> access.requireCreation(9L, targets));
        when(students.findActiveChatbotIdentitiesByStudentIds(targets)).thenReturn(List.of(
                new ActiveStudentIdentity(21L, 31L), new ActiveStudentIdentity(22L, 32L)));
        assertThatCode(() -> access.requireCreation(9L, targets)).doesNotThrowAnyException();
    }

    @Test
    void jobAccessRequiresMatchingExamAndIntactRosterBeforeAuthorizingDownloads() {
        var job = mock(ReportGenerationJob.class);
        var exam = mock(Exam.class);
        when(exam.getId()).thenReturn(9L);
        when(job.getExam()).thenReturn(exam);
        missing(() -> access.requireJob(31L, job));
        when(job.getStudentIds()).thenReturn(null, targets);
        when(job.getTotalReports()).thenReturn(1, 2);
        missing(() -> access.requireJob(9L, job));
        missing(() -> access.requireJob(9L, job));

        actor(Role.OWNER);
        when(students.findAccountLinksByStudentIds(targets)).thenReturn(List.of(
                new StudentAccountLink(21L, 31L), new StudentAccountLink(22L, 32L)));
        assertThatCode(() -> access.requireJob(9L, job)).doesNotThrowAnyException();
    }

    private void actor(Role role) {
        UserContextHolder.setUserRole(role);
        when(auth.getActiveUserRole(11L)).thenReturn(Optional.of(role.name()));
    }

    private void denied(Runnable operation) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(CommonErrorCode.FORBIDDEN));
    }

    private void missing(Runnable operation) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ExamErrorCode.RESULT_NOT_FOUND));
    }
}
