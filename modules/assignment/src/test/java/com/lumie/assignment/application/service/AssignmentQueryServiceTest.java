package com.lumie.assignment.application.service;

import com.lumie.assignment.application.dto.response.AssignmentResponse;
import com.lumie.assignment.application.dto.response.AssignmentSubmissionStatusResponse;
import com.lumie.assignment.application.dto.response.SubmissionResponse;
import com.lumie.assignment.application.port.out.AssignmentAudienceReadPort;
import com.lumie.assignment.application.port.out.AssignmentAudienceReadPort.Targets;
import com.lumie.assignment.domain.entity.Assignment;
import com.lumie.assignment.domain.entity.AssignmentRecipient;
import com.lumie.assignment.domain.entity.AssignmentSubmission;
import com.lumie.common.exception.BusinessException;
import com.lumie.assignment.application.port.out.AssignmentPersistencePort;
import com.lumie.assignment.application.port.out.AssignmentRecipientPersistencePort;
import com.lumie.assignment.application.port.out.AssignmentSubmissionPersistencePort;
import com.lumie.assignment.domain.vo.AssignmentSearchCriteria;
import com.lumie.assignment.domain.vo.AssignmentStatus;
import com.lumie.assignment.domain.vo.EvaluationMode;
import com.lumie.assignment.domain.vo.SubmissionMode;
import com.lumie.assignment.domain.vo.SubmissionStatus;
import com.lumie.classroom.api.ClassService;
import com.lumie.exam.api.ExamService;
import com.lumie.student.api.StudentService;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.common.test.TenantContextExtension;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith({MockitoExtension.class, TenantContextExtension.class})
@DisplayName("AssignmentQueryService 테스트")
class AssignmentQueryServiceTest {

    @Mock private AssignmentPersistencePort assignmentRepository;
    @Mock private AssignmentSubmissionPersistencePort submissionRepository;
    @Mock private AssignmentAudienceReadPort audienceReadPort;
    @Mock private AssignmentRecipientPersistencePort recipientRepository;
    @Mock private AssignmentRecipientService recipientService;
    @Mock private ClassService classService;
    @Mock private StudentService studentService;
    @Mock private ExamService examService;
    @Mock private AssignmentLifecycleService lifecycleService;
    @InjectMocks private AssignmentQueryService queryService;

    @Test
    @DisplayName("getAssignment 성공 시 AssignmentResponse를 반환한다")
    void getAssignment_success() throws Exception {
        Assignment entity = buildAssignment(1L);
        given(assignmentRepository.findById(1L)).willReturn(Optional.of(entity));
        given(audienceReadPort.findByAssignmentId(1L))
                .willReturn(new Targets(List.of(1L), List.of()));

        AssignmentResponse response = queryService.getAssignment(1L);

        assertThat(response.id()).isEqualTo(1L);
        assertThat(response.status()).isEqualTo(AssignmentStatus.ACTIVE);
        verify(lifecycleService).closeOverdueAssignment(1L);
    }

    @Test
    @DisplayName("getAssignment 존재하지 않으면 AssignmentNotFoundException이 발생한다")
    void getAssignment_notFound_throwsException() {
        given(assignmentRepository.findById(999L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> queryService.getAssignment(999L))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("listAssignments 성공 시 페이지네이션된 결과를 반환한다")
    void listAssignments_success() throws Exception {
        Assignment entity = buildAssignment(1L);
        PageQuery pageable = PageQuery.of(0, 20, List.of());
        PageResult<Assignment> page = PageResult.of(List.of(entity), pageable, 1);

        given(assignmentRepository.findAll(any(AssignmentSearchCriteria.class), eq(pageable))).willReturn(page);
        given(audienceReadPort.findByAssignmentIds(List.of(1L)))
                .willReturn(java.util.Map.of(1L, new Targets(List.of(1L), List.of())));

        PageResult<AssignmentResponse> response = queryService.listAssignments(1L, null, pageable);

        assertThat(response.items()).hasSize(1);
        assertThat(response.items().get(0).status()).isEqualTo(AssignmentStatus.ACTIVE);
    }

    @Test
    @DisplayName("listAssignments 필터 조건을 AssignmentSearchCriteria로 전달한다")
    void listAssignments_withFilters() throws Exception {
        PageQuery pageable = PageQuery.of(0, 20, List.of());
        PageResult<Assignment> emptyPage = PageResult.of(List.of(), pageable, 0);

        given(assignmentRepository.findAll(any(AssignmentSearchCriteria.class), eq(pageable))).willReturn(emptyPage);

        PageResult<AssignmentResponse> response = queryService.listAssignments(
                1L, AssignmentStatus.ACTIVE, pageable);

        assertThat(response.items()).isEmpty();
    }

    @Test
    @DisplayName("listAssignments는 마감이 지난 ACTIVE 과제를 응답에서 CLOSED로 표시한다")
    void listAssignments_overdueActive_returnsClosedStatus() throws Exception {
        Assignment entity = buildAssignment(
                1L,
                AssignmentStatus.ACTIVE,
                Instant.parse("2000-01-01T00:00:00Z"));
        PageQuery pageable = PageQuery.of(0, 20, List.of());
        PageResult<Assignment> page = PageResult.of(List.of(entity), pageable, 1);

        given(assignmentRepository.findAll(any(AssignmentSearchCriteria.class), eq(pageable))).willReturn(page);
        given(audienceReadPort.findByAssignmentIds(List.of(1L)))
                .willReturn(java.util.Map.of(1L, new Targets(List.of(1L), List.of())));

        PageResult<AssignmentResponse> response = queryService.listAssignments(1L, null, pageable);

        assertThat(response.items()).hasSize(1);
        assertThat(response.items().get(0).status()).isEqualTo(AssignmentStatus.CLOSED);
    }

    @Test
    @DisplayName("getAssignmentsByClass 성공 시 해당 수업의 과제 목록을 반환한다")
    void getAssignmentsByClass_success() throws Exception {
        Assignment entity = buildAssignment(1L);
        PageQuery pageable = PageQuery.of(0, 20, List.of());
        PageResult<Assignment> page = PageResult.of(List.of(entity), pageable, 1);

        given(assignmentRepository.findByTargetClassId(1L, pageable)).willReturn(page);
        given(audienceReadPort.findByAssignmentIds(List.of(1L)))
                .willReturn(java.util.Map.of(1L, new Targets(List.of(1L), List.of())));

        PageResult<AssignmentResponse> response = queryService.getAssignmentsByClass(1L, pageable);

        assertThat(response.items()).hasSize(1);
    }

    @Test
    @DisplayName("getSubmissions 성공 시 제출 목록을 반환한다")
    void getSubmissions_success() throws Exception {
        given(assignmentRepository.findById(1L)).willReturn(Optional.of(buildAssignment(1L)));
        stubCurrentResults();
        AssignmentSubmission submission = AssignmentSubmission.create(1L, 42L);
        submission.submitExam(java.util.Map.of("1", "1"), 90L, 10);
        setField(submission, "id", 10L);

        PageQuery pageable = PageQuery.of(0, 20, List.of());
        PageResult<AssignmentSubmission> page = PageResult.of(List.of(submission), pageable, 1);

        given(submissionRepository.findByAssignmentId(1L, pageable)).willReturn(page);

        PageResult<SubmissionResponse> response = queryService.getSubmissions(1L, pageable);

        assertThat(response.items()).hasSize(1);
        assertThat(response.items().get(0).studentId()).isEqualTo(42L);
        assertThat(response.items().get(0).score()).isEqualTo(100);
        assertThat(response.items().get(0).answers()).containsEntry("1", "2");
        assertThat(response.items().get(0).gradeValue()).isEqualTo("1");
        assertThat(response.items().get(0).passed()).isTrue();
    }

    @Test
    @DisplayName("공식 결과가 없는 과거 제출은 답안·점수를 보존하고 판정은 비운다")
    void getSubmissions_missingOfficialResult_preservesSubmissionWithoutVerdict() throws Exception {
        given(assignmentRepository.findById(1L)).willReturn(Optional.of(buildAssignment(1L)));
        given(examService.getResultsForAssignment(eq("test-tenant"), any()))
                .willReturn(java.util.Map.of());
        AssignmentSubmission submission = AssignmentSubmission.create(1L, 42L);
        submission.submitExam(java.util.Map.of("1", "1"), 90L, 10);
        PageQuery pageable = PageQuery.of(0, 20, List.of());
        given(submissionRepository.findByAssignmentId(1L, pageable))
                .willReturn(PageResult.of(List.of(submission), pageable, 1));

        SubmissionResponse response = queryService.getSubmissions(1L, pageable).items().get(0);

        assertThat(response.answers()).containsEntry("1", "1");
        assertThat(response.score()).isEqualTo(10);
        assertThat(response.passed()).isNull();
        assertThat(response.gradeValue()).isNull();
    }

    @Test
    @DisplayName("getSubmissionStatuses는 대상 학생 이름을 함께 반환한다")
    void getSubmissionStatuses_includesStudentName() throws Exception {
        stubCurrentResults();
        Assignment entity = buildAssignment(1L);
        AssignmentSubmission submission = AssignmentSubmission.createForRecipient(1L, 42L, 100L);
        submission.submitExam(java.util.Map.of("1", "1"), 90L, 10);
        setField(submission, "id", 10L);

        given(assignmentRepository.findById(1L)).willReturn(Optional.of(entity));
        AssignmentRecipient recipient = AssignmentRecipient.create(1L, 42L);
        setField(recipient, "id", 100L);
        given(recipientRepository.findByAssignmentId(1L)).willReturn(List.of(recipient));
        given(submissionRepository.findAllByAssignmentId(1L)).willReturn(List.of(submission));
        given(studentService.getStudentsByIds("test-tenant", List.of(42L)))
                .willReturn(new StudentService.StudentListData(
                        List.of(new StudentService.StudentData(
                                42L, 7L, "김루미", "010-0000-0000", true, null, null)),
                        1,
                        0,
                        1));

        List<AssignmentSubmissionStatusResponse> response = queryService.getSubmissionStatuses(1L);

        assertThat(response).hasSize(1);
        assertThat(response.get(0).studentId()).isEqualTo(42L);
        assertThat(response.get(0).studentName()).isEqualTo("김루미");
        assertThat(response.get(0).status()).isEqualTo(SubmissionStatus.GRADED);
    }

    @Test
    @DisplayName("getStudentSubmissions 성공 시 해당 학생의 제출 목록을 반환한다")
    void getStudentSubmissions_success() throws Exception {
        given(assignmentRepository.findById(1L)).willReturn(Optional.of(buildAssignment(1L)));
        stubCurrentResults();
        AssignmentSubmission submission = AssignmentSubmission.create(1L, 42L);
        submission.submitExam(java.util.Map.of("1", "1"), 90L, 10);
        setField(submission, "id", 10L);

        PageQuery pageable = PageQuery.of(0, 20, List.of());
        PageResult<AssignmentSubmission> page = PageResult.of(List.of(submission), pageable, 1);

        given(submissionRepository.findByAssignmentIdAndStudentId(1L, 42L, pageable)).willReturn(page);

        PageResult<SubmissionResponse> response = queryService.getStudentSubmissions(1L, 42L, pageable);

        assertThat(response.items()).hasSize(1);
    }

    @Test
    @DisplayName("학생별 과거 제출도 공식 결과가 없으면 판정을 만들지 않는다")
    void getStudentSubmissions_missingOfficialResult_hasNoVerdict() throws Exception {
        given(assignmentRepository.findById(1L)).willReturn(Optional.of(buildAssignment(1L)));
        given(examService.getResultsForAssignment(eq("test-tenant"), any()))
                .willReturn(java.util.Map.of());
        AssignmentSubmission submission = AssignmentSubmission.create(1L, 42L);
        submission.submitExam(java.util.Map.of("1", "1"), 90L, 10);
        PageQuery pageable = PageQuery.of(0, 20, List.of());
        given(submissionRepository.findByAssignmentIdAndStudentId(1L, 42L, pageable))
                .willReturn(PageResult.of(List.of(submission), pageable, 1));

        SubmissionResponse response = queryService.getStudentSubmissions(1L, 42L, pageable)
                .items().get(0);

        assertThat(response.score()).isEqualTo(10);
        assertThat(response.passed()).isNull();
        assertThat(response.gradeValue()).isNull();
    }

    @Test
    void getStudentGradesReturnsAnEmptyPageWhenNoRecipientsExist() throws Exception {
        PageQuery pageable = PageQuery.of(0, 20, List.of());
        given(assignmentRepository.findById(1L)).willReturn(Optional.of(buildAssignment(1L)));
        given(recipientRepository.findByAssignmentId(1L)).willReturn(List.of());

        var result = queryService.getStudentGrades(1L, null, null, null, null, pageable);

        assertThat(result.items()).isEmpty();
        assertThat(result.total()).isZero();
    }

    @Test
    void getStudentGradesSupportsScoreDateAndDefaultSorts() throws Exception {
        Assignment assignment = buildAssignment(1L);
        AssignmentRecipient first = AssignmentRecipient.create(1L, 42L);
        AssignmentRecipient second = AssignmentRecipient.create(1L, 43L);
        setField(first, "id", 100L);
        setField(second, "id", 101L);
        AssignmentSubmission low = AssignmentSubmission.createForRecipient(1L, 42L, 100L);
        low.submitExam(java.util.Map.of("1", "1"), 1000L, 40);
        AssignmentSubmission high = AssignmentSubmission.createForRecipient(1L, 43L, 101L);
        high.submitExam(java.util.Map.of("1", "2"), 1001L, 80);
        given(assignmentRepository.findById(1L)).willReturn(Optional.of(assignment));
        given(recipientRepository.findByAssignmentId(1L)).willReturn(List.of(first, second));
        given(studentService.getStudentsByIds("test-tenant", List.of(42L, 43L)))
                .willReturn(new StudentService.StudentListData(List.of(), 0, 0, 0));
        given(classService.getEnrolledClassesForStudents("test-tenant", List.of(42L, 43L))).willReturn(List.of());
        given(examService.getStudentGradesForAssignment("test-tenant", 10L)).willReturn(List.of());
        given(submissionRepository.findAllByAssignmentId(1L)).willReturn(List.of(low, high));

        var scoreOrder = PageQuery.of(0, 20,
                List.of(new PageQuery.Order("totalScore", PageQuery.Direction.DESC)));
        var scoreResults = queryService.getStudentGrades(1L, null, null, null, null, scoreOrder);
        assertThat(scoreResults.items()).extracting(row -> row.score()).containsExactly(80, 40);

        var dateOrder = PageQuery.of(0, 20,
                List.of(new PageQuery.Order("submittedAt", PageQuery.Direction.ASC)));
        assertThat(queryService.getStudentGrades(1L, null, null, null, null, dateOrder).items()).hasSize(2);
        assertThat(queryService.getStudentGrades(1L, null, null, null, null,
                PageQuery.of(0, 20, List.of())).items()).hasSize(2);
    }

    @Test
    void currentStudentAssignmentLoadsQuestionResultsForAnOfficialSubmission() throws Exception {
        UserContextHolder.setUserId(7L);
        Assignment assignment = buildAssignment(1L);
        AssignmentSubmission submission = AssignmentSubmission.create(1L, 42L);
        submission.submitExam(java.util.Map.of("1", "1"), 900L, 50);
        given(assignmentRepository.findById(1L)).willReturn(Optional.of(assignment));
        given(submissionRepository.findFirstByAssignmentIdAndStudentId(1L, 42L))
                .willReturn(Optional.of(submission));
        given(recipientService.canSubmit(1L, 42L)).willReturn(true);
        given(studentService.getStudentsByUserIds("test-tenant", List.of(7L)))
                .willReturn(new StudentService.StudentListData(
                        List.of(new StudentService.StudentData(42L, 7L, "Rumi", null, true, null, null)),
                        1, 0, 1));
        given(examService.getExamForAssignment("test-tenant", 10L)).willReturn(Optional.of(examData()));
        given(examService.getQuestionResultsForAssignment("test-tenant", 900L)).willReturn(List.of());

        try {
            var result = queryService.getCurrentStudentAssignment(1L);
            assertThat(result.submission()).isNotNull();
            assertThat(result.exam().id()).isEqualTo(10L);
            assertThat(result.questionResults()).isEmpty();
        } finally {
            UserContextHolder.clear();
        }
    }

    @Test
    void questionResultsAreSuppressedWhenAssignmentHidesThem() {
        Assignment assignment = Assignment.create(Instant.parse("2099-04-15T23:59:00Z"), 100, null,
                AssignmentStatus.ACTIVE, SubmissionMode.EXAM_MANUAL, EvaluationMode.EXAM_AUTO,
                10L, true, true, false, false, false);

        assertThat(StudentSubmissionProjection.questionResults(assignment, List.of())).isEmpty();
    }

    @Test
    void questionResultsExposeMaximumAndEarnedScoresSeparately() {
        Assignment assignment = Assignment.create(Instant.parse("2099-04-15T23:59:00Z"), 100, null,
                AssignmentStatus.ACTIVE, SubmissionMode.EXAM_MANUAL, EvaluationMode.EXAM_AUTO,
                10L, true, true, false, true, false);
        var question = new ExamService.QuestionGradeData(1L, 1, "3", false, 2, 0, "4", "객관식");
        var response = StudentSubmissionProjection.questionResults(assignment, List.of(question)).getFirst();
        assertThat(response.score()).isZero();
        assertThat(response.maxScore()).isEqualTo(2);
        assertThat(response.correctAnswer()).isNull();
        Assignment hidden = Assignment.create(Instant.parse("2099-04-15T23:59:00Z"), 100, null,
                AssignmentStatus.ACTIVE, SubmissionMode.EXAM_MANUAL, EvaluationMode.EXAM_AUTO,
                10L, false, true, false, true, false);
        var hiddenResponse = StudentSubmissionProjection.questionResults(hidden, List.of(question)).getFirst();
        assertThat(hiddenResponse.maxScore()).isNull();
        assertThat(hiddenResponse.score()).isNull();
    }

    private void stubCurrentResults() {
        given(examService.getResultsForAssignment(eq("test-tenant"), any()))
                .willReturn(java.util.Map.of(90L, new ExamService.AssignmentResultData(
                        42L, java.util.Map.of("1", "2"), 100, true, 1)));
    }

    @Test
    @DisplayName("getCurrentStudentAssignments는 종료된 과제도 학생 목록에 포함한다")
    void getCurrentStudentAssignments_includesClosedAssignments() throws Exception {
        UserContextHolder.setUserId(7L);
        Assignment activeAssignment = buildAssignment(1L, AssignmentStatus.ACTIVE);
        Assignment closedAssignment = buildAssignment(2L, AssignmentStatus.CLOSED);

        given(studentService.getStudentsByUserIds("test-tenant", List.of(7L)))
                .willReturn(new StudentService.StudentListData(
                        List.of(new StudentService.StudentData(
                                42L, 7L, "김루미", "010-0000-0000", true, null, null)),
                        1,
                        0,
                        1));
        given(recipientService.findEligibleAssignmentIds(42L)).willReturn(List.of(1L, 2L));
        given(assignmentRepository.findByIdIn(List.of(1L, 2L))).willReturn(List.of(activeAssignment, closedAssignment));
        given(examService.getExamForAssignment(any(), eq(10L))).willReturn(Optional.of(examData()));

        try {
            List<AssignmentResponse> response = queryService.getCurrentStudentAssignments();

            assertThat(response).extracting(AssignmentResponse::status)
                    .containsExactly(AssignmentStatus.ACTIVE, AssignmentStatus.CLOSED);
        } finally {
            UserContextHolder.clear();
        }
    }

    @Test
    @DisplayName("삭제된 반에만 속한 수신자는 기존 제출만 조회하고 다시 제출할 수 없다")
    void getCurrentStudentAssignment_afterLastSourceRemovedIsReadOnly() throws Exception {
        UserContextHolder.setUserId(7L);
        Assignment assignment = buildAssignment(1L);
        AssignmentSubmission submission = AssignmentSubmission.create(1L, 42L);
        submission.submit("기존 제출", List.of());
        given(studentService.getStudentsByUserIds("test-tenant", List.of(7L)))
                .willReturn(new StudentService.StudentListData(
                        List.of(new StudentService.StudentData(
                                42L, 7L, "김루미", null, true, null, null)), 1, 0, 1));
        given(assignmentRepository.findById(1L)).willReturn(Optional.of(assignment));
        given(submissionRepository.findFirstByAssignmentIdAndStudentId(1L, 42L))
                .willReturn(Optional.of(submission));

        try {
            var detail = queryService.getCurrentStudentAssignment(1L);
            assertThat(detail.canSubmit()).isFalse();
            assertThat(detail.submission()).isNotNull();
            assertThat(detail.submission().content()).isEqualTo("기존 제출");
        } finally {
            UserContextHolder.clear();
        }
    }

    // -- helpers --

    private Assignment buildAssignment(Long id) throws Exception {
        return buildAssignment(id, AssignmentStatus.ACTIVE);
    }

    private Assignment buildAssignment(Long id, AssignmentStatus status) throws Exception {
        return buildAssignment(id, status, futureDueDate());
    }

    private Assignment buildAssignment(Long id, AssignmentStatus status, Instant dueDate) throws Exception {
        Assignment entity = Assignment.create(
                dueDate,
                100,
                null,
                status,
                SubmissionMode.EXAM_MANUAL,
                EvaluationMode.EXAM_AUTO,
                10L,
                true,
                true,
                false,
                true,
                false);
        setField(entity, "id", id);
        return entity;
    }

    private Instant futureDueDate() {
        return Instant.parse("2099-04-15T23:59:00Z");
    }

    private void setField(Object target, String fieldName, Object value) throws Exception {
        Class<?> clazz = target.getClass();
        while (clazz != null) {
            try {
                Field field = clazz.getDeclaredField(fieldName);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException e) {
                clazz = clazz.getSuperclass();
            }
        }
    }

    private ExamService.ExamAssignmentData examData() {
        return new ExamService.ExamAssignmentData(
                10L,
                "전용 시험",
                "GRADED",
                "ABSOLUTE",
                "NINE_GRADE",
                2,
                100,
                null,
                List.of());
    }
}
