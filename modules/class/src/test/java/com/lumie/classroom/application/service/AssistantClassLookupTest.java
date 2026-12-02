package com.lumie.classroom.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.lumie.classroom.application.port.out.ClassPersistencePort;
import com.lumie.classroom.application.port.out.ClassEnrollmentPersistencePort;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

class AssistantClassLookupTest {
    private final ClassPersistencePort classes=mock(ClassPersistencePort.class);
    private final ClassEnrollmentPersistencePort enrollments=mock(ClassEnrollmentPersistencePort.class);
    private final ClassQueryService service=new ClassQueryService(classes,enrollments,mock(StaffService.class),mock(StudentService.class));
    @Test void exactNameAndPermittedIdsArePassedToTheOwningQuery() {
        var page=PageRequest.of(0,21);
        when(classes.findExactName("A반",List.of(1L),page)).thenReturn(Page.empty(page));
        assertThat(service.findExactAssistantClasses(" A반 ",List.of(1L),page)).isEmpty();
        verify(classes).findExactName("A반",List.of(1L),page);
    }
    @Test void emptyPermissionScopeCannotBecomeAnUnrestrictedLookup() {
        assertThat(service.findExactAssistantClasses("A반",List.of(),PageRequest.of(0,21))).isEmpty();
        verifyNoInteractions(classes);
    }
    @Test void unionCohortIsDistinctAndKeepsTheExplicitVisibilityRestriction() {
        when(enrollments.findCurrentStudentIds(List.of(1L,2L),List.of(11L,12L))).thenReturn(List.of(11L,12L));
        assertThat(service.getAssistantCurrentCohort(List.of(2L,1L,2L),List.of(11L,12L))).containsExactly(11L,12L);
        verify(enrollments).findCurrentStudentIds(List.of(1L,2L),List.of(11L,12L));
    }
    @Test void emptyVisibleCohortDoesNotTurnIntoAnAcademyWideRead() {
        assertThat(service.getAssistantCurrentCohort(List.of(1L),List.of())).isEmpty();
        verifyNoInteractions(enrollments);
    }
}
