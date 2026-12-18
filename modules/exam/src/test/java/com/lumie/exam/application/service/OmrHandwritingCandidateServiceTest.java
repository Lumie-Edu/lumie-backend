package com.lumie.exam.application.service;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.domain.vo.OmrHandwritingSuggestions;
import com.lumie.exam.domain.vo.OmrHandwritingSuggestions.Match;
import com.lumie.exam.domain.vo.OmrHandwritingSuggestions.Status;
import com.lumie.exam.application.port.out.OmrServicePort;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.student.api.StudentService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OmrHandwritingCandidateServiceTest {
    private final OmrSubmissionService.Tx submissions = mock(OmrSubmissionService.Tx.class);
    private final OmrGradingFormService forms = mock(OmrGradingFormService.class);
    private final OmrStoragePort storage = mock(OmrStoragePort.class);
    private final OmrServicePort worker = mock(OmrServicePort.class);
    private final StudentService students = mock(StudentService.class);
    private final OmrHandwritingCandidateService service =
            new OmrHandwritingCandidateService(submissions, forms, storage, worker, students);

    private final OmrHandwritingRequestedEvent event =
            new OmrHandwritingRequestedEvent("academy", 1L, 2L, 3L, 4L, 0);

    @Test
    void skipsSubmissionsThatAreNotEligible() {
        TenantContextHolder.withinContext("academy", 1L,
                () -> service.process(event));
        verifyNoInteractions(forms, storage, worker, students);
    }

    @Test
    void returnsIndependentNameAndPhoneCandidatesWithoutIncludingInactiveStudents() {
        byte[] image = {1};
        var form = new OmrServicePort.HandwritingForm(null, null);
        var phoneMatch = new StudentService.StudentData(9L, 1L, "박민지", "01012345678", true, null, null);
        var nameMatch = new StudentService.StudentData(10L, 2L, "홍길동", "01087654321", true, null, null);
        var formerStudent = new StudentService.StudentData(11L, 3L, "홍길동", "01033333333", false, null, null);
        when(submissions.loadHandwritingImageKey(2L, 3L)).thenReturn("test-scan");
        when(forms.forHandwriting(2L)).thenReturn(form);
        when(storage.getObject("test-scan")).thenReturn(image);
        when(worker.readHandwriting(image, "academy", form))
                .thenReturn(new OmrServicePort.HandwritingReading("홍길동", "12345678"));
        when(students.getStudentByPhone("academy", "01012345678")).thenReturn(Optional.of(phoneMatch));
        when(students.searchUserIds("academy", "홍길동")).thenReturn(List.of(2L, 3L));
        when(students.getStudentsByUserIds("academy", List.of(2L, 3L)))
                .thenReturn(new StudentService.StudentListData(List.of(nameMatch, formerStudent), 2, 0, 2));

        TenantContextHolder.withinContext("academy", 1L, () -> service.process(event));

        verify(submissions).completeHandwriting(event, new OmrHandwritingSuggestions(Status.READY, List.of(
                new Match(9L, false, true), new Match(10L, true, false))));
    }

    @Test
    void missingOrUnavailableImagesDoNotOverwriteSubmissionState() throws InterruptedException {
        var listener = new com.lumie.exam.adapter.in.event.OmrHandwritingRequestedListener(service);
        when(submissions.loadHandwritingImageKey(2L, 3L))
                .thenThrow(new com.lumie.common.exception.BusinessException(
                        com.lumie.exam.domain.exception.ExamErrorCode.RESULT_NOT_FOUND))
                .thenReturn("test-scan");
        listener.onHandwritingRequested(event);
        verifyNoInteractions(forms, storage, worker, students);
        when(forms.forHandwriting(2L)).thenThrow(new com.lumie.common.exception.BusinessException(
                com.lumie.exam.domain.exception.ExamErrorCode.OMR_HANDWRITING_UNAVAILABLE));
        listener.onHandwritingRequested(event);
        verify(submissions).completeHandwriting(event, new OmrHandwritingSuggestions(Status.UNAVAILABLE, List.of()));
    }

    @Test
    void fetchReturnsPendingOrCurrentActiveStudentsOnly() {
        var nameMatch = new StudentService.StudentData(10L, 2L, "홍길동", "01087654321", true, null, null);
        var inactive = new StudentService.StudentData(11L, 3L, "홍길동", "01033333333", false, null, null);
        var noPhone = new StudentService.StudentData(12L, 4L, "홍길동", null, true, null, null);
        var ids = List.of(9L, 10L, 11L, 12L);
        var matches = ids.stream().map(id -> new Match(id, true, false)).toList();
        when(submissions.loadHandwritingSuggestions(2L, 3L)).thenReturn(OmrHandwritingSuggestions.pending())
                .thenReturn(new OmrHandwritingSuggestions(Status.READY, matches));
        when(students.getStudentsByIds("academy", ids)).thenReturn(new StudentService.StudentListData(
                List.of(nameMatch, inactive, noPhone), 3, 0, 3));
        TenantContextHolder.withinContext("academy", 1L, () -> {
            org.assertj.core.api.Assertions.assertThat(service.get(2L, 3L).status()).isEqualTo(Status.PENDING);
            org.assertj.core.api.Assertions.assertThat(service.get(2L, 3L).candidates())
                    .extracting(com.lumie.exam.application.dto.response.OmrHandwritingCandidateResponse::studentId)
                    .containsExactly(10L);
        });
        verifyNoInteractions(worker, storage);
    }

    @Test
    void absentOrUnreadableTextDoesNotUseTheRoster() {
        byte[] image = {1};
        var form = new OmrServicePort.HandwritingForm(null, null);
        when(submissions.loadHandwritingImageKey(2L, 3L)).thenReturn("test-scan");
        when(forms.forHandwriting(2L)).thenReturn(form);
        when(storage.getObject("test-scan")).thenReturn(image);
        when(worker.readHandwriting(image, "academy", form)).thenReturn(
                new OmrServicePort.HandwritingReading(null, "012"),
                new OmrServicePort.HandwritingReading("홍길동", null),
                new OmrServicePort.HandwritingReading(null, "12345678"));
        when(students.searchUserIds("academy", "홍길동")).thenReturn(List.of());
        var match = new StudentService.StudentData(9L, 1L, "박민지", "01012345678", true, null, null);
        when(students.getStudentByPhone("academy", "01012345678")).thenReturn(Optional.of(match));
        TenantContextHolder.withinContext("academy", 1L, () -> {
            service.process(event);
            verifyNoInteractions(students);
            service.process(event);
            service.process(event);
        });
        verify(submissions, org.mockito.Mockito.times(2)).completeHandwriting(
                event, new OmrHandwritingSuggestions(Status.READY, List.of()));
        verify(submissions).completeHandwriting(event,
                new OmrHandwritingSuggestions(Status.READY, List.of(new Match(9L, false, true))));
    }

}
