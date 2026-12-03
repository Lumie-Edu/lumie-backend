package com.lumie.classroom.application.service;

import com.lumie.common.paging.PageResult;

import com.lumie.common.adapter.paging.SpringPaging;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.lumie.classroom.application.port.out.ClassPersistencePort;
import com.lumie.classroom.application.port.out.ClassEnrollmentPersistencePort;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

class ChatbotClassLookupTest {
    private final ClassPersistencePort classes=mock(ClassPersistencePort.class);
    private final ClassEnrollmentPersistencePort enrollments=mock(ClassEnrollmentPersistencePort.class);
    private final ClassQueryService service=new ClassQueryService(classes,enrollments,mock(StaffService.class),mock(StudentService.class));
    @Test void exactNameAndPermittedIdsArePassedToTheOwningQuery() {
        var page=SpringPaging.from(PageRequest.of(0,21));
        when(classes.findExactName("A반",List.of(1L),page)).thenReturn(PageResult.of(List.of(), page, 0));
        assertThat(service.findExactChatbotClasses(" A반 ",List.of(1L),page).items()).isEmpty();
        verify(classes).findExactName("A반",List.of(1L),page);
    }
    @Test void emptyPermissionScopeCannotBecomeAnUnrestrictedLookup() {
        assertThat(service.findExactChatbotClasses("A반", List.of(), SpringPaging.from(PageRequest.of(0, 21))).items()).isEmpty();
        verifyNoInteractions(classes);
    }
    @Test void unionCohortIsDistinctAndKeepsTheExplicitVisibilityRestriction() {
        when(enrollments.findCurrentStudentIds(List.of(1L,2L),List.of(11L,12L))).thenReturn(List.of(11L,12L));
        assertThat(service.getChatbotCurrentCohort(List.of(2L,1L,2L),List.of(11L,12L))).containsExactly(11L,12L);
        verify(enrollments).findCurrentStudentIds(List.of(1L,2L),List.of(11L,12L));
    }
    @Test void emptyVisibleCohortDoesNotTurnIntoAnAcademyWideRead() {
        assertThat(service.getChatbotCurrentCohort(List.of(1L),List.of())).isEmpty();
        verifyNoInteractions(enrollments);
    }
}
