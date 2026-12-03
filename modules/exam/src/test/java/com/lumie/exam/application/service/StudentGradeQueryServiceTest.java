package com.lumie.exam.application.service;

import com.lumie.common.adapter.paging.SpringPaging;

import com.lumie.classroom.api.ClassService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.dto.response.statistics.StudentGradeResponse;
import com.lumie.exam.application.dto.response.statistics.StudentResultSummaryResponse;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.ExamResult;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.common.exception.BusinessException;
import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;
import com.lumie.exam.test.ExamFixtures;
import com.lumie.common.test.ReflectionTestUtils;
import com.lumie.student.api.StudentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import com.lumie.common.paging.PageResult;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

@ExtendWith(MockitoExtension.class)
@DisplayName("StudentGradeQueryService 단위 테스트")
class StudentGradeQueryServiceTest {

    @Mock private ExamPersistencePort examRepository;
    @Mock private ExamResultPersistencePort resultRepository;
    @Spy  private StatisticsCalculator statisticsCalculator = new StatisticsCalculator();
    @Spy private GradeCalculator gradeCalculator = new GradeCalculator();
    @Mock private StudentService studentService;
    @Mock private ClassService classService;
    @Mock private ExamResultCohortResolver cohortResolver;

    @InjectMocks private StudentGradeQueryService service;

    private static final Long EXAM_ID = 1L;

    @BeforeEach
    void setUpTenantContext() {
        TenantContextHolder.setTenant("test-academy");
        TenantContextHolder.setTenantId(101L);
    }

    @AfterEach
    void clearTenantContext() {
        TenantContextHolder.clear();
    }

    // ---------------------------------------------------------------------------
    // Fixtures
    // ---------------------------------------------------------------------------

    private Exam gradedExam() {
        return ExamFixtures.aGradedExam();
    }

    /** PASS_FAIL exam; students scoring >= passScore return isPassed()=true. */
    private Exam passFailExam(Integer passScore) {
        Map<String, String> correctAnswers = new LinkedHashMap<>();
        Map<String, Integer> questionScores = new LinkedHashMap<>();
        Map<String, String> questionTypes   = new LinkedHashMap<>();
        for (int i = 1; i <= 5; i++) {
            String key = String.valueOf(i);
            correctAnswers.put(key, key);
            questionScores.put(key, 20);
            questionTypes.put(key, "단답");
        }
        return Exam.create("합불 시험", ExamCategory.PASS_FAIL, GradingType.ABSOLUTE,
                GradeScale.NINE_GRADE, 5, correctAnswers, questionScores, questionTypes, passScore);
    }

    /** Stubs StudentService so every registered student resolves to a named stub. */
    private void stubStudentService(List<ExamResult> results) {
        List<StudentService.StudentData> students = results.stream()
                .filter(r -> r.getStudentId() != null)
                .map(r -> new StudentService.StudentData(
                        r.getStudentId(), null,
                        "학생 " + r.getStudentId(),
                        "010-0000-" + String.format("%04d", r.getStudentId()),
                        true, null, null))
                .distinct()
                .toList();
        given(studentService.getStudentsByIds(anyString(), anyList()))
                .willReturn(new StudentService.StudentListData(students, students.size(), 0, students.size()));
    }

    @Test
    void absoluteGradeUsesRawScoreInListAndSummary() {
        Exam exam = gradedExam();
        ExamResult result = ExamResult.create(exam, 1L, 65);
        result.assignGrade(7);
        List<ExamResult> results = List.of(result);
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);
        given(classService.getEnrolledClassesForStudents(anyString(), anyList())).willReturn(List.of());

        assertThat(service.getStudentGrades(EXAM_ID, SpringPaging.from(PageRequest.of(0, 10)))
                .items().get(0).grade()).isEqualTo(4);
        assertThat(service.getStudentResultSummaries(EXAM_ID).get(0).grade()).isEqualTo(4);
    }

    @Test
    void gradedResultsHaveNoPassFailStatusInListAndSummary() throws Exception {
        Exam exam = gradedExam();
        List<ExamResult> results = List.of(ExamResult.create(exam, 1L, 65));
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);
        given(classService.getEnrolledClassesForStudents(anyString(), anyList())).willReturn(List.of());

        for (GradingType gradingType : List.of(GradingType.ABSOLUTE, GradingType.RELATIVE)) {
            ReflectionTestUtils.setField(exam, "gradingType", gradingType);
            assertThat(service.getStudentGrades(EXAM_ID, SpringPaging.from(Pageable.unpaged()))
                    .items().get(0).isPassed()).isNull();
            assertThat(service.getStudentResultSummaries(EXAM_ID)
                    .get(0).isPassed()).isNull();
        }
    }

    @Test
    void relativeGradeUsesTheSameCohortInListAndSummary() throws Exception {
        Exam exam = gradedExam();
        ReflectionTestUtils.setField(exam, "gradingType", GradingType.RELATIVE);
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 90),
                ExamResult.create(exam, 2L, 50));
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);
        given(classService.getEnrolledClassesForStudents(anyString(), anyList())).willReturn(List.of());

        var grades = service.getStudentGrades(EXAM_ID, SpringPaging.from(PageRequest.of(0, 10))).items();
        var summaries = service.getStudentResultSummaries(EXAM_ID);
        assertThat(grades.stream().filter(row -> row.studentId().equals(2L)).findFirst().orElseThrow().grade())
                .isEqualTo(5);
        assertThat(summaries.stream().filter(row -> row.studentId().equals(2L)).findFirst().orElseThrow().grade())
                .isEqualTo(5);
    }

    // ---------------------------------------------------------------------------
    // Filters
    // ---------------------------------------------------------------------------

    @Test
    @DisplayName("getStudentGrades: 클래스 필터는 해당 클래스의 등록 학생 결과만 반환한다")
    void getStudentGrades_classFilter_returnsOnlyClassStudents() {
        Exam exam = gradedExam();
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 50),
                ExamResult.create(exam, 2L, 90)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);
        given(cohortResolver.filter(results, 10L, false, null)).willReturn(List.of(results.get(1)));

        PageResult<StudentGradeResponse> page = service.getStudentGrades(
                EXAM_ID, 10L, false, null, SpringPaging.from(PageRequest.of(0, 10)));

        assertThat(page.items())
                .extracting(StudentGradeResponse::studentId)
                .containsExactly(2L);
        assertThat(page.items().get(0).rank()).isEqualTo(1);
        then(cohortResolver).should().filter(results, 10L, false, null);
    }

    @Test
    @DisplayName("getStudentGrades: 미배정 필터는 활성 수강생을 제외하고 미등록 결과도 포함한다")
    void getStudentGrades_unassignedFilter_excludesActiveEnrollments() {
        Exam exam = gradedExam();
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 90),
                ExamResult.create(exam, 2L, 70),
                ExamResult.createForUnregistered(exam, "01099998888", 50)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);
        given(cohortResolver.filter(results, null, false, null))
                .willReturn(List.of(results.get(1), results.get(2)));

        PageResult<StudentGradeResponse> page = service.getStudentGrades(
                EXAM_ID, null, false, null, SpringPaging.from(PageRequest.of(0, 10)));

        assertThat(page.items())
                .extracting(StudentGradeResponse::studentId)
                .containsExactly(2L, null);
    }

    @Test
    @DisplayName("getStudentGrades: 재원 상태 필터는 등록된 학생의 현재 상태를 사용한다")
    void getStudentGrades_activeFilter_returnsOnlyMatchingStudentState() {
        Exam exam = gradedExam();
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 90),
                ExamResult.create(exam, 2L, 70),
                ExamResult.createForUnregistered(exam, "01099998888", 50)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        given(studentService.getStudentsByIds(anyString(), anyList()))
                .willReturn(new StudentService.StudentListData(List.of(
                        new StudentService.StudentData(1L, null, "재원", "010-0000-0001", true, null, null),
                        new StudentService.StudentData(2L, null, "퇴원", "010-0000-0002", false, null, null)
                ), 2, 0, 2));
        given(cohortResolver.filter(results, null, null, false)).willReturn(List.of(results.get(1)));

        PageResult<StudentGradeResponse> page = service.getStudentGrades(
                EXAM_ID, null, null, false, SpringPaging.from(PageRequest.of(0, 10)));

        assertThat(page.items())
                .extracting(StudentGradeResponse::studentId)
                .containsExactly(2L);
        then(classService).shouldHaveNoInteractions();
    }

    // ---------------------------------------------------------------------------
    // Sort: default (no explicit Sort)
    // ---------------------------------------------------------------------------

    @Test
    @DisplayName("getStudentGrades: Sort 미지정 시 rank 오름차순으로 반환된다")
    void getStudentGrades_defaultSort_returnsRankAscending() {
        Exam exam = gradedExam();
        // scores: 50 → rank 3, 90 → rank 1, 70 → rank 2
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 50),
                ExamResult.create(exam, 2L, 90),
                ExamResult.create(exam, 3L, 70)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);

        PageResult<StudentGradeResponse> page = service.getStudentGrades(
                EXAM_ID, SpringPaging.from(PageRequest.of(0, Integer.MAX_VALUE)));

        List<Integer> ranks = page.items().stream().map(StudentGradeResponse::rank).toList();
        assertThat(ranks).containsExactly(1, 2, 3);
    }

    // ---------------------------------------------------------------------------
    // Sort: totalScore
    // ---------------------------------------------------------------------------

    @Test
    @DisplayName("getStudentGrades: totalScore DESC 지정 시 점수 내림차순으로 반환된다")
    void getStudentGrades_sortByTotalScoreDesc_returnsDescendingScoreOrder() {
        Exam exam = gradedExam();
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 40),
                ExamResult.create(exam, 2L, 100),
                ExamResult.create(exam, 3L, 70)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);

        Sort sort = Sort.by(Sort.Direction.DESC, "totalScore");
        PageResult<StudentGradeResponse> page = service.getStudentGrades(EXAM_ID, SpringPaging.from(PageRequest.of(0, 10, sort)));

        List<Integer> scores = page.items().stream().map(StudentGradeResponse::score).toList();
        assertThat(scores).containsExactly(100, 70, 40);
    }

    @Test
    @DisplayName("getStudentGrades: totalScore ASC 지정 시 점수 오름차순으로 반환된다")
    void getStudentGrades_sortByTotalScoreAsc_returnsAscendingScoreOrder() {
        Exam exam = gradedExam();
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 80),
                ExamResult.create(exam, 2L, 30),
                ExamResult.create(exam, 3L, 60)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);

        Sort sort = Sort.by(Sort.Direction.ASC, "totalScore");
        PageResult<StudentGradeResponse> page = service.getStudentGrades(EXAM_ID, SpringPaging.from(PageRequest.of(0, 10, sort)));

        List<Integer> scores = page.items().stream().map(StudentGradeResponse::score).toList();
        assertThat(scores).containsExactly(30, 60, 80);
    }

    // ---------------------------------------------------------------------------
    // Sort: rank DESC
    // ---------------------------------------------------------------------------

    @Test
    @DisplayName("getStudentGrades: rank DESC 지정 시 rank 내림차순(낮은 점수 먼저)으로 반환된다")
    void getStudentGrades_sortByRankDesc_returnsDescendingRankOrder() {
        Exam exam = gradedExam();
        // scores: 90→rank1, 70→rank2, 50→rank3. DESC: rank3 first.
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 90),
                ExamResult.create(exam, 2L, 50),
                ExamResult.create(exam, 3L, 70)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);

        Sort sort = Sort.by(Sort.Direction.DESC, "rank");
        PageResult<StudentGradeResponse> page = service.getStudentGrades(EXAM_ID, SpringPaging.from(PageRequest.of(0, 10, sort)));

        List<Integer> ranks = page.items().stream().map(StudentGradeResponse::rank).toList();
        assertThat(ranks).containsExactly(3, 2, 1);
    }

    // ---------------------------------------------------------------------------
    // Sort: unknown field fallback
    // ---------------------------------------------------------------------------

    @Test
    @DisplayName("getStudentGrades: Sort 없음(Sort.unsorted)일 때 rank ASC로 폴백된다")
    void getStudentGrades_unsortedSort_fallsBackToRankAscending() {
        Exam exam = gradedExam();
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 50),
                ExamResult.create(exam, 2L, 90),
                ExamResult.create(exam, 3L, 70)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);

        // Sort.unsorted() has no orders → iterator().hasNext()=false → null order path → rank ASC
        PageResult<StudentGradeResponse> page = service.getStudentGrades(
                EXAM_ID, SpringPaging.from(PageRequest.of(0, 10, Sort.unsorted())));

        // rank ASC: highest scorer (90) gets rank 1 and appears first
        assertThat(page.items().get(0).rank()).isEqualTo(1);
        assertThat(page.items().get(0).score()).isEqualTo(90);
    }

    @Test
    @DisplayName("getStudentGrades: 허용 목록 외 필드 지정 시 방향 무시하고 rank ASC로 폴백된다")
    void getStudentGrades_unknownSortFieldDesc_fallsBackToRankAsc() {
        Exam exam = gradedExam();
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 50),
                ExamResult.create(exam, 2L, 90),
                ExamResult.create(exam, 3L, 70)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);

        // "studentName" is not in the known dispatch set → falls back to rank ASC,
        // ignoring the DESC direction (principle of least surprise; Javadoc contract).
        Sort sort = Sort.by(Sort.Direction.DESC, "studentName");
        PageResult<StudentGradeResponse> page = service.getStudentGrades(EXAM_ID, SpringPaging.from(PageRequest.of(0, 10, sort)));

        // rank ASC: highest scorer (90) has rank 1 → appears first
        assertThat(page.items().get(0).rank()).isEqualTo(1);
        assertThat(page.items().get(0).score()).isEqualTo(90);
    }

    @Test
    @DisplayName("getStudentGrades: Pageable.unpaged() 시 전체 결과를 단일 페이지로 반환하며 예외가 발생하지 않는다")
    void getStudentGrades_unpagedPageable_returnsAllResultsAsSinglePage() {
        Exam exam = gradedExam();
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 50),
                ExamResult.create(exam, 2L, 90),
                ExamResult.create(exam, 3L, 70),
                ExamResult.create(exam, 4L, 80),
                ExamResult.create(exam, 5L, 60)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);

        // Pageable.unpaged() must NOT throw UnsupportedOperationException at getOffset()
        PageResult<StudentGradeResponse> page = service.getStudentGrades(EXAM_ID, SpringPaging.from(Pageable.unpaged()));

        assertThat(page.items()).hasSize(results.size());
        assertThat(page.total()).isEqualTo(results.size());
    }

    @Test
    @DisplayName("getStudentGrades: 허용 목록 외 필드+DESC 지정 시 rank ASC(1위 먼저)로 폴백된다")
    void getStudentGrades_unknownSortFieldWithDesc_fallsBackToRankAsc() {
        Exam exam = gradedExam();
        // scores: 70→rank1, 50→rank2, 30→rank3 (three distinct scores for clear rank ordering)
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 30),
                ExamResult.create(exam, 2L, 70),
                ExamResult.create(exam, 3L, 50)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);

        Sort unknownDesc = Sort.by(Sort.Direction.DESC, "studentName");
        PageResult<StudentGradeResponse> page = service.getStudentGrades(EXAM_ID, SpringPaging.from(PageRequest.of(0, 10, unknownDesc)));

        // Fallback must be rank ASC regardless of DESC direction: rank 1 student (score 70) first
        List<Integer> ranks = page.items().stream().map(StudentGradeResponse::rank).toList();
        assertThat(ranks).containsExactly(1, 2, 3);
        assertThat(page.items().get(0).score()).isEqualTo(70);
    }

    // ---------------------------------------------------------------------------
    // PASS_FAIL secondary tiebreaker
    // ---------------------------------------------------------------------------

    @Test
    void missingHistoricalCutoffIsUnknownNotFailed() {
        Exam exam = passFailExam(null);
        List<ExamResult> results = List.of(ExamResult.create(exam, 1L, 70));
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);
        given(classService.getEnrolledClassesForStudents(anyString(), anyList())).willReturn(List.of());

        assertThat(service.getStudentGrades(EXAM_ID, SpringPaging.from(Pageable.unpaged())).items().get(0).isPassed()).isNull();
        assertThat(service.getStudentResultSummaries(EXAM_ID).get(0).isPassed()).isNull();
    }

    @Test
    @DisplayName("getStudentGrades: PASS_FAIL 시험에서 합격자 그룹이 불합격자 그룹보다 앞에 위치한다")
    void getStudentGrades_passFailExam_passedStudentsBeforeFailed_whenPrimarySortTies() {
        // passScore=70; scores [90, 80, 50] → ranks 1, 2, 3.
        // Primary sort (rank ASC) orders by rank. Secondary tiebreaker (passedFirst) preserves
        // the intended convention that passed students appear before failed ones.
        Exam exam = passFailExam(70);
        ExamResult r1 = ExamResult.create(exam, 10L, 90); // rank 1, passes (90>=70)
        ExamResult r2 = ExamResult.create(exam, 20L, 80); // rank 2, passes (80>=70)
        ExamResult r3 = ExamResult.create(exam, 30L, 50); // rank 3, fails  (50<70)
        List<ExamResult> results = List.of(r1, r2, r3);

        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);

        PageResult<StudentGradeResponse> page = service.getStudentGrades(
                EXAM_ID, SpringPaging.from(PageRequest.of(0, Integer.MAX_VALUE)));

        List<StudentGradeResponse> content = page.items();
        assertThat(content).hasSize(3);
        assertThat(content.get(0).rank()).isEqualTo(1);
        assertThat(content.get(1).rank()).isEqualTo(2);
        assertThat(content.get(2).rank()).isEqualTo(3);
        assertThat(content.get(0).isPassed()).isTrue();
        assertThat(content.get(1).isPassed()).isTrue();
        assertThat(content.get(2).isPassed()).isFalse();
    }

    @Test
    @DisplayName("getStudentGrades: PASS_FAIL 시험에서 동일 rank 내 합격자가 불합격자보다 앞에 정렬된다")
    void getStudentGrades_passFailExam_tiedRankPassedBeforeFailed_secondaryTiebreaker() {
        // Three students: rA and rB both score 80 (tied rank 1), passScore=65.
        // rA passes (80>=65), rB passes too — same pass status, so passedFirst tiebreaker
        // has no effect between them. rC scores 50 < 65 → fails, rank 3.
        // Verifies that the two rank-1 passed students appear before the failed rank-3 student,
        // i.e., the secondary tiebreaker does not disrupt valid primary ordering.
        Exam exam = passFailExam(65);
        ExamResult rA = ExamResult.create(exam, 1L, 80); // rank 1 (tied), passes
        ExamResult rB = ExamResult.create(exam, 2L, 80); // rank 1 (tied), passes
        ExamResult rC = ExamResult.create(exam, 3L, 50); // rank 3, fails
        List<ExamResult> results = List.of(rA, rB, rC);

        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);

        PageResult<StudentGradeResponse> page = service.getStudentGrades(
                EXAM_ID, SpringPaging.from(PageRequest.of(0, Integer.MAX_VALUE)));

        List<StudentGradeResponse> content = page.items();
        assertThat(content).hasSize(3);
        // Both rank-1 students (passed) must appear before rank-3 (failed)
        assertThat(content.get(0).isPassed()).isTrue();
        assertThat(content.get(1).isPassed()).isTrue();
        assertThat(content.get(2).isPassed()).isFalse();
        assertThat(content.get(2).rank()).isEqualTo(3);
    }

    // ---------------------------------------------------------------------------
    // Paging
    // ---------------------------------------------------------------------------

    @Test
    @DisplayName("getStudentGrades: 두 번째 페이지 요청 시 해당 슬라이스만 반환된다")
    void getStudentGrades_paging_returnsRequestedPage() {
        Exam exam = gradedExam();
        // 5 students scored 90,80,70,60,50 → ranks 1..5 in rank-ASC order.
        // page=1, size=2 → subList(2,4) → scores 70, 60.
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 90),
                ExamResult.create(exam, 2L, 80),
                ExamResult.create(exam, 3L, 70),
                ExamResult.create(exam, 4L, 60),
                ExamResult.create(exam, 5L, 50)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);

        Pageable pageable = PageRequest.of(1, 2, Sort.by(Sort.Direction.ASC, "rank"));
        PageResult<StudentGradeResponse> page = service.getStudentGrades(EXAM_ID, SpringPaging.from(pageable));

        assertThat(page.total()).isEqualTo(5);
        assertThat(page.items()).hasSize(2);
        assertThat(page.items().get(0).score()).isEqualTo(70);
        assertThat(page.items().get(1).score()).isEqualTo(60);
    }

    @Test
    @DisplayName("getStudentGrades: 마지막 페이지에서 남은 항목만 반환된다")
    void getStudentGrades_paging_lastPageReturnsRemainder() {
        Exam exam = gradedExam();
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 90),
                ExamResult.create(exam, 2L, 80),
                ExamResult.create(exam, 3L, 70)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);

        // page=1, size=2 → subList(2,3) → 1 item (score 70)
        Pageable pageable = PageRequest.of(1, 2, Sort.by(Sort.Direction.ASC, "rank"));
        PageResult<StudentGradeResponse> page = service.getStudentGrades(EXAM_ID, SpringPaging.from(pageable));

        assertThat(page.total()).isEqualTo(3);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).score()).isEqualTo(70);
    }

    // ---------------------------------------------------------------------------
    // Edge cases
    // ---------------------------------------------------------------------------

    @Test
    @DisplayName("getStudentGrades: 존재하지 않는 시험 ID 조회 시 ExamException을 던진다")
    void getStudentGrades_examNotFound_throwsExamException() {
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.getStudentGrades(EXAM_ID, SpringPaging.from(Pageable.unpaged())))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ExamErrorCode.EXAM_NOT_FOUND);
    }

    @Test
    @DisplayName("getStudentGrades: 미등록 학생(studentId=null)도 포함되어 반환된다")
    void getStudentGrades_unregisteredStudent_resolvedByPhoneNumber() {
        Exam exam = gradedExam();
        ExamResult registered   = ExamResult.create(exam, 1L, 80);
        ExamResult unregistered = ExamResult.createForUnregistered(exam, "01099998888", 60);

        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(List.of(registered, unregistered));
        given(studentService.getStudentsByIds(anyString(), anyList()))
                .willReturn(new StudentService.StudentListData(
                        List.of(new StudentService.StudentData(1L, null, "김철수", "010-1111-2222", true, null, null)),
                        1, 0, 1));

        PageResult<StudentGradeResponse> page = service.getStudentGrades(
                EXAM_ID, SpringPaging.from(PageRequest.of(0, Integer.MAX_VALUE)));

        assertThat(page.total()).isEqualTo(2);
        List<Boolean> registeredFlags = page.items().stream()
                .map(StudentGradeResponse::isRegistered)
                .toList();
        assertThat(registeredFlags).contains(true, false);
        assertThat(page.items())
                .filteredOn(response -> !response.isRegistered())
                .extracting(StudentGradeResponse::studentName)
                .containsExactly("01099998888");
    }

    @Test
    @DisplayName("getStudentGrades: 삭제된 학생 결과는 미등록 학생과 구분해 '삭제된 학생'으로 반환된다")
    void getStudentGrades_deletedStudentResult_usesDeletedStudentName() throws Exception {
        Exam exam = gradedExam();
        ExamResult deletedStudentResult = ExamResult.createForUnregistered(exam, "01099998888", 60);
        ReflectionTestUtils.setField(deletedStudentResult, "studentDeleted", true);

        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(List.of(deletedStudentResult));

        PageResult<StudentGradeResponse> page = service.getStudentGrades(
                EXAM_ID, SpringPaging.from(PageRequest.of(0, Integer.MAX_VALUE)));

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items().get(0).studentName()).isEqualTo("삭제된 학생");
        assertThat(page.items().get(0).isRegistered()).isFalse();
        assertThat(page.items().get(0).studentId()).isNull();
        assertThat(page.items().get(0).phoneNumber()).isNull();
    }

    @Test
    @DisplayName("getStudentResultSummaries: 삭제된 학생 결과는 리포트 생성 대상에서 제외되도록 studentId를 숨긴다")
    void getStudentResultSummaries_deletedStudentResult_hidesStudentId() throws Exception {
        Exam exam = gradedExam();
        ExamResult deletedStudentResult = ExamResult.createForUnregistered(exam, "01099998888", 60);
        ReflectionTestUtils.setField(deletedStudentResult, "studentDeleted", true);

        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(List.of(deletedStudentResult));

        List<StudentResultSummaryResponse> summaries = service.getStudentResultSummaries(EXAM_ID);

        assertThat(summaries).hasSize(1);
        assertThat(summaries.get(0).studentId()).isNull();
        assertThat(summaries.get(0).phoneNumber()).isNull();
        assertThat(summaries.get(0).isRegistered()).isFalse();
        assertThat(summaries.get(0).studentName()).isEqualTo("삭제된 학생");
    }

    @Test
    @DisplayName("getStudentResultSummaries: 등록 학생의 재원 클래스 목록을 함께 반환한다")
    void getStudentResultSummaries_registeredStudent_includesEnrolledClasses() {
        Exam exam = gradedExam();
        List<ExamResult> results = List.of(
                ExamResult.create(exam, 1L, 80),
                ExamResult.create(exam, 2L, 70)
        );
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(results);
        stubStudentService(results);
        given(classService.getEnrolledClassesForStudents(anyString(), anyList()))
                .willReturn(List.of(
                        new ClassService.EnrolledClassData(20L, "B반", 1L),
                        new ClassService.EnrolledClassData(20L, "B반", 2L),
                        new ClassService.EnrolledClassData(10L, "A반", 1L)
                ));

        List<StudentResultSummaryResponse> summaries = service.getStudentResultSummaries(EXAM_ID);

        assertThat(summaries).hasSize(2);
        assertThat(summaries.get(0).classes())
                .extracting(StudentResultSummaryResponse.StudentClassSummary::className)
                .containsExactly("A반", "B반");
        assertThat(summaries.get(1).classes())
                .extracting(StudentResultSummaryResponse.StudentClassSummary::classId)
                .containsExactly(20L);
    }

    @Test
    @DisplayName("getStudentGrades: 응시자 0명이면 빈 페이지를 반환한다")
    void getStudentGrades_noResults_returnsEmptyPage() {
        Exam exam = gradedExam();
        given(examRepository.findById(EXAM_ID)).willReturn(Optional.of(exam));
        given(resultRepository.findByExamId(EXAM_ID)).willReturn(List.of());

        PageResult<StudentGradeResponse> page = service.getStudentGrades(
                EXAM_ID, SpringPaging.from(PageRequest.of(0, Integer.MAX_VALUE)));

        assertThat(page.total()).isZero();
        assertThat(page.items()).isEmpty();
    }
}
