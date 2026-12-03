package com.lumie.classroom.adapter.out.persistence;

import com.lumie.classroom.adapter.in.internal.ClassEnrollmentApprovalAdapter;
import com.lumie.classroom.adapter.in.internal.ClassServiceAdapter;
import com.lumie.classroom.api.ClassEnrollmentApprovalService.ClassTarget;
import com.lumie.classroom.api.ClassService.AssignedClass;
import com.lumie.classroom.api.ClassService.ChatbotClassName;
import com.lumie.classroom.api.ClassService.EnrolledClassData;
import com.lumie.classroom.api.ClassService.MembershipState;
import com.lumie.classroom.application.port.out.ClassEnrollmentPersistencePort.StudentClassLink;
import com.lumie.classroom.application.port.out.ClassPersistencePort.ChatbotClassRow;
import com.lumie.classroom.application.service.ClassCommandService;
import com.lumie.classroom.application.service.ClassQueryService;
import com.lumie.classroom.domain.vo.EnrollmentStatus;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.lumie.common.adapter.paging.SpringPaging;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatbotClassProjectionTest {
    private final ClassJpaRepository classRows = mock(ClassJpaRepository.class);
    private final ClassEnrollmentJpaRepository enrollmentRows = mock(ClassEnrollmentJpaRepository.class);
    private final ClassPersistenceAdapter classes = new ClassPersistenceAdapter(classRows);
    private final ClassEnrollmentPersistenceAdapter enrollments = new ClassEnrollmentPersistenceAdapter(enrollmentRows);
    private final ClassCommandService commands = mock(ClassCommandService.class);
    private final ClassServiceAdapter service = new ClassServiceAdapter(
            new ClassQueryService(classes, enrollments, mock(StaffService.class), mock(StudentService.class)), commands);

    @BeforeEach
    void tenant() {
        TenantContextHolder.setTenant("test");
        TenantContextHolder.setTenantId(7L);
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void classSearchRespectsVisibilityAndPreservesCreationTimeWhenPresent() {
        var page = PageRequest.of(0, 21, Sort.by("id"));
        var created = Instant.parse("2026-11-28T00:00:00Z");
        var row = new ChatbotClassRow(5L, "A반", created);
        var undated = new ChatbotClassRow(6L, "A반", null);
        when(classRows.findExactChatbotName("A반", page)).thenReturn(new PageImpl<>(List.of(row, undated)));
        when(classRows.findExactVisibleChatbotName("A반", List.of(5L), page)).thenReturn(new PageImpl<>(List.of(row)));
        when(classRows.findChatbotClassById(5L)).thenReturn(Optional.of(row));
        when(classRows.findChatbotClassById(6L)).thenReturn(Optional.of(undated));
        var names = List.of(new ChatbotClassName(5L, "A반"));
        when(classRows.chatbotClassNames(List.of(5L))).thenReturn(names);

        var found = service.findExactChatbotClasses("test", " A반 ", null);
        assertThat(found.totalCount()).isEqualTo(2);
        assertThat(found.classes()).extracting(item -> item.createdAt()).containsExactly(created.toString(), null);
        assertThat(service.findExactChatbotClasses("test", " A반 ", List.of(5L)).totalCount()).isEqualTo(1);
        assertThat(service.findExactChatbotClasses("test", "A반", List.of()).classes()).isEmpty();
        assertThat(classes.findExactName("A반", List.of(), SpringPaging.from(page)).items()).isEmpty();
        assertThat(service.getChatbotClass("test", 5L).orElseThrow().name()).isEqualTo("A반");
        assertThat(service.getChatbotClass("test", 6L).orElseThrow().createdAt()).isNull();
        assertThat(service.chatbotClassNames(List.of())).isEmpty();
        assertThat(service.chatbotClassNames(List.of(5L))).isEqualTo(names);
    }

    @Test
    void teacherAndStudentLookupsApplyTheirOwnBoundsAndReturnCurrentMembership() {
        when(classRows.findChatbotAssignedClassIds(11, PageRequest.ofSize(1001))).thenReturn(List.of(5L));
        when(classRows.findCurrentTeacherIdsByExactClassName("A반", PageRequest.ofSize(2))).thenReturn(List.of(11L));
        var assigned = List.of(new AssignedClass(5L, "A반"));
        when(classRows.findChatbotClassesByTeacherId(11, PageRequest.of(0, 201))).thenReturn(assigned);
        when(enrollmentRows.findCurrentClassNamesByStudentId(21, PageRequest.ofSize(51))).thenReturn(List.of("A반"));
        when(enrollmentRows.findCurrentStudentClassLinks(List.of(21L)))
                .thenReturn(List.of(new StudentClassLink(5L, "A반", 21L)));

        assertThat(service.findChatbotAssignedClassIds(11, 1001)).containsExactly(5L);
        assertThat(service.findCurrentTeacherIdsByExactClassName(" A반 ")).containsExactly(11L);
        assertThat(service.findChatbotClassesByTeacherId(11, 201)).isEqualTo(assigned);
        assertThat(service.findCurrentClassNamesByStudentId(21, 51)).containsExactly("A반");
        assertThat(service.getEnrolledClassesForStudents("test", List.of(21L)))
                .containsExactly(new EnrolledClassData(5L, "A반", 21L));
    }

    @Test
    void boundedCohortsAreDistinctAndEmptyVisibilityNeverBroadensTheQuery() {
        when(enrollmentRows.findCurrentStudentIds(List.of(5L, 6L))).thenReturn(List.of(22L, 21L, 22L));
        when(enrollmentRows.findVisibleCurrentStudentIds(List.of(5L, 6L), List.of(21L))).thenReturn(List.of(21L));
        when(enrollmentRows.countCurrentStudents(List.of(5L))).thenReturn(2L);
        when(enrollmentRows.findChatbotMembershipStatuses(21, List.of(5L))).thenReturn(List.of(EnrollmentStatus.ENROLLED));
        when(enrollmentRows.findChatbotMembershipStatuses(21, List.of(6L))).thenReturn(List.of(EnrollmentStatus.DROPPED));
        when(enrollmentRows.findCurrentlyEnrolledCandidates(List.of(21L, 31L))).thenReturn(List.of(21L));

        assertThat(service.getChatbotCurrentCohort("test", List.of(6L, 5L, 5L), null).studentIds()).containsExactly(21L, 22L);
        assertThat(service.getChatbotCurrentCohort("test", List.of(6L, 5L), List.of(21L, 21L)).studentIds()).containsExactly(21L);
        assertThat(service.getChatbotCurrentCohort("test", List.of(5L), List.of()).studentIds()).isEmpty();
        assertThat(service.getChatbotCurrentCohort("test", List.of(), null).studentIds()).isEmpty();
        assertThat(enrollments.findCurrentStudentIds(List.of(), null)).isEmpty();
        assertThat(enrollments.findCurrentStudentIds(List.of(5L), List.of())).isEmpty();
        assertThat(service.countChatbotCurrentStudents("test", List.of(5L))).isEqualTo(2);
        assertThat(service.countChatbotCurrentStudents("test", List.of())).isZero();
        assertThat(service.chatbotMembershipState(21, List.of(5L))).isEqualTo(MembershipState.CURRENT);
        assertThat(service.chatbotMembershipState(21, List.of(6L))).isEqualTo(MembershipState.WITHDRAWN);
        assertThat(service.chatbotMembershipState(21, List.of())).isEqualTo(MembershipState.NO_CURRENT_MEMBERSHIP);
        assertThat(service.findCurrentlyEnrolledCandidates(List.of(21L, 31L))).containsExactly(21L);
        assertThat(service.findCurrentlyEnrolledCandidates(List.of())).isEmpty();
    }

    @Test
    void invalidLookupsFailBeforeReadingAnyClassOrEnrollmentRows() {
        var oversized = Collections.nCopies(1001, 5L);
        for (String name : new String[]{null, "  ", "x".repeat(201)}) {
            invalid(() -> service.findCurrentTeacherIdsByExactClassName(name));
            invalid(() -> service.findExactChatbotClasses("test", name, null));
        }
        invalid(() -> service.findExactChatbotClasses("test", "A반", oversized));
        for (int limit : new int[]{0, 1002}) invalid(() -> service.findChatbotAssignedClassIds(11, limit));
        for (int limit : new int[]{0, 202}) invalid(() -> service.findChatbotClassesByTeacherId(11, limit));
        for (int limit : new int[]{0, 52}) invalid(() -> service.findCurrentClassNamesByStudentId(21, limit));
        invalid(() -> service.findChatbotAssignedClassIds(0, 1));
        invalid(() -> service.findChatbotClassesByTeacherId(0, 1));
        invalid(() -> service.findCurrentClassNamesByStudentId(0, 1));
        invalid(() -> service.countChatbotCurrentStudents("test", null));
        invalid(() -> service.countChatbotCurrentStudents("test", oversized));
        invalid(() -> service.getChatbotCurrentCohort("test", null, null));
        invalid(() -> service.getChatbotCurrentCohort("test", oversized, null));
        invalid(() -> service.findCurrentlyEnrolledCandidates(oversized));
        verifyNoInteractions(classRows, enrollmentRows);
    }

    @Test
    void approvedEnrollmentUsesTheExactReviewedTarget() {
        var adapter = new ClassEnrollmentApprovalAdapter(classes, enrollments, commands);
        var target = new ClassTarget(5, 2, "A반");
        when(classRows.findExactEnrollmentTargets("A반", PageRequest.ofSize(2))).thenReturn(List.of(target));
        when(enrollmentRows.existsByClassEntityIdAndStudentId(5L, 21L)).thenReturn(true);
        when(commands.enrollConfirmed(target, 22)).thenReturn(true);
        assertThat(adapter.findExactClassTargets("A반")).containsExactly(target);
        assertThat(adapter.hasEnrollment(5, 21)).isTrue();
        assertThat(adapter.enrollConfirmed(target, 22)).isTrue();
    }

    private void invalid(Runnable read) {
        assertThatThrownBy(read::run).isInstanceOf(BusinessException.class);
    }
}
