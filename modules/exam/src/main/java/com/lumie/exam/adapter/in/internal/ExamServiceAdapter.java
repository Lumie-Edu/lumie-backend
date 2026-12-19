package com.lumie.exam.adapter.in.internal;

import com.lumie.common.paging.PageQuery;

import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.api.ExamService;
import com.lumie.exam.application.dto.request.CreateExamRequest;
import com.lumie.exam.application.service.ExamCommandService;
import com.lumie.exam.application.service.ExamQuestionTypeService;
import com.lumie.exam.application.service.GradeCalculator;
import com.lumie.exam.domain.entity.ExamResult;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.service.ResultCommandService;
import com.lumie.exam.application.service.StudentGradeQueryService;
import com.lumie.exam.application.service.ChatbotExamQueryService;
import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.vo.ExamCategory;
import com.lumie.exam.domain.vo.ExamSource;
import com.lumie.exam.domain.vo.GradeScale;
import com.lumie.exam.domain.vo.GradingType;
import com.lumie.common.tenant.TenantContextHolder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.time.Instant;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.IntStream;

@Slf4j
@Component
@RequiredArgsConstructor
public class ExamServiceAdapter implements ExamService {

    private final ExamResultPersistencePort examResultRepository;
    private final ExamPersistencePort examRepository;
    private final ResultCommandService resultCommandService;
    private final ExamCommandService examCommandService;
    private final GradeCalculator gradeCalculator;
    private final StudentGradeQueryService studentGradeQueryService;
    private final ExamQuestionTypeService examQuestionTypeService;
    private final ChatbotExamQueryService chatbotQueries;
    @Override public ChatbotScoreHistory getChatbotStudentHistory(String tenantSlug,Long studentId,Long examId,int page,int size) {
        return withinTenant(tenantSlug,() -> chatbotQueries.studentHistory(studentId,examId,page,size));
    }

    @Override public ChatbotExamMatches findExactChatbotExams(String tenantSlug,String name,List<Long> permissionStudentIds) {
        return withinTenant(tenantSlug,() -> chatbotQueries.findExact(name,permissionStudentIds));
    }
    @Override public Optional<ChatbotExamDescriptor> getChatbotExam(String tenantSlug,Long examId,List<Long> permissionStudentIds) {
        return withinTenant(tenantSlug,() -> chatbotQueries.get(examId,permissionStudentIds));
    }
    @Override
    public ChatbotExamMatches findExactChatbotAssignmentExams(String tenantSlug, String name) {
        return withinTenant(tenantSlug, () -> chatbotQueries.findExactAssignmentExam(name));
    }

    @Override
    public Optional<ChatbotExamDescriptor> getChatbotAssignmentExam(String tenantSlug, Long examId) {
        return withinTenant(tenantSlug, () -> chatbotQueries.getAssignmentExam(examId));
    }

    @Override public ChatbotExamAggregate summarizeChatbotExam(String tenantSlug,Long examId,List<Long> cohortStudentIds,Integer scoreBelow) {
        return withinTenant(tenantSlug,() -> chatbotQueries.summarize(examId,cohortStudentIds,scoreBelow));
    }

    @Override
    public void seedTenantQuestionTypeDefaults(String tenantSlug, Long tenantId, List<String> subjects) {
        TenantContextHolder.withinContext(tenantSlug, tenantId,
                () -> examQuestionTypeService.seedDefaultQuestionTypesIfEmpty(subjects));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, AssignmentResultData> getResultsForAssignment(String tenantSlug, Long examId) {
        return withinTenant(tenantSlug, () -> {
            var results = examResultRepository.findByExamId(examId);
            var scores = results.stream().map(ExamResult::getTotalScore).toList();
            Map<Long, AssignmentResultData> data = new HashMap<>();
            for (var result : results) {
                Exam exam = result.getExam();
                Map<String, String> answers = new LinkedHashMap<>();
                result.getQuestionResults().forEach(question -> answers.put(
                        String.valueOf(question.getQuestionNumber()), question.getSelectedChoice()));
                Integer grade = gradeCalculator.resolveStoredOrRelativeGrade(exam, result, scores);
                data.put(result.getId(), new AssignmentResultData(result.getStudentId(), answers,
                        result.getTotalScore(), exam.isPassFail() ? result.passStatus() : null, grade));
            }
            return data;
        });
    }

    @Override
    @Transactional(readOnly = true)
    public List<StudentGradeData> getStudentGradesForAssignment(String tenantSlug, Long examId) {
        return withinTenant(tenantSlug, () -> studentGradeQueryService.getStudentGrades(examId, PageQuery.unpaged(List.of()))
                .items().stream()
                .map(grade -> new StudentGradeData(
                        grade.resultId(), grade.studentId(), grade.phoneNumber(), grade.isRegistered(),
                        grade.studentName(), grade.score(), grade.rank(), grade.percentile(), grade.grade(),
                        grade.examCategory().name(), grade.isPassed(), grade.submittedAt().toString()))
                .toList());
    }

    @Override
    @Transactional(readOnly = true)
    public List<ChatbotExamData> searchChatbotExams(String tenantSlug, String keyword) {
        String normalized = keyword == null ? "" : keyword.strip().toLowerCase(java.util.Locale.ROOT);
        return withinTenant(tenantSlug, () -> java.util.Arrays.stream(ExamSource.values())
                .flatMap(source -> examRepository.findBySource(source).stream())
                .filter(exam -> exam.getName().toLowerCase(java.util.Locale.ROOT).contains(normalized))
                .sorted(Comparator.comparing(Exam::getName).thenComparing(Exam::getId))
                .limit(50)
                .map(exam -> new ChatbotExamData(
                        exam.getId(), exam.getName(), exam.getCategory().name(),
                        exam.getGradingType() == null ? null : exam.getGradingType().name(),
                        exam.getGradeScale() == null ? null : exam.getGradeScale().name(),
                        exam.getPassScore()))
                .toList());
    }

    @Override
    @Transactional(readOnly = true)
    public ChatbotExamStatisticsData getChatbotExamStatistics(String tenantSlug, Long examId) {
        return withinTenant(tenantSlug, () -> {
            List<StudentGradeData> grades = getStudentGradesForAssignment(tenantSlug, examId);
            TreeMap<Integer, Long> distribution = new TreeMap<>();
            grades.forEach(grade -> distribution.merge(grade.score(), 1L, Long::sum));
            Double average = grades.isEmpty() ? null
                    : grades.stream().mapToInt(StudentGradeData::score).average().orElseThrow();
            return new ChatbotExamStatisticsData(grades.size(), average, distribution, Instant.now().toString());
        });
    }

    @Override
    @Transactional(readOnly = true)
    public List<ChatbotStudentScoreData> getChatbotStudentScores(String tenantSlug, Long examId, Long studentId) {
        return withinTenant(tenantSlug, () -> {
            String examName = examRepository.findById(examId).map(Exam::getName).orElse(null);
            return getStudentGradesForAssignment(tenantSlug, examId).stream()
                    .filter(grade -> studentId.equals(grade.studentId()))
                    .map(grade -> new ChatbotStudentScoreData(
                            grade.studentId(), grade.score(), grade.grade(), grade.isPassed(),
                            examName, grade.submittedAt()))
                    .toList();
        });
    }

    @Override
    @Transactional
    public Long createExamForAssignment(String tenantSlug, CreateExamData request) {
        return withinTenant(tenantSlug, () -> examCommandService.createAssignmentExam(
                toCreateExamRequest(request), request.omrTemplateId()));
    }

    @Override
    @Transactional
    public void deleteExamForAssignment(String tenantSlug, Long examId) {
        withinTenant(tenantSlug, () -> {
            if (examId == null) {
                throw new BusinessException(ExamErrorCode.EXAM_NOT_FOUND);
            }
            Exam exam = examRepository.findById(examId)
                    .filter(candidate -> candidate.getSource() == ExamSource.ASSIGNMENT)
                    .orElseThrow(() -> new BusinessException(ExamErrorCode.EXAM_NOT_FOUND));
            examCommandService.deleteExam(exam.getId());
            return null;
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ExamAssignmentData> getExamForAssignment(String tenantSlug, Long examId) {
        return withinTenant(tenantSlug, () -> {
            if (examId == null) {
                return Optional.empty();
            }
            return examRepository.findById(examId)
                    .map(this::toAssignmentData);
        });
    }

    @Override
    public List<OmrQuestionInput> assignmentOmrInput(String tenantSlug, Long examId, int count) {
        return withinTenant(tenantSlug, () -> resultCommandService.assignmentOmrInput(examId, count));
    }

    @Override
    public List<OmrPreviewItem> previewAssignmentOmr(String tenantSlug, Long examId, int count, byte[] image) {
        return withinTenant(tenantSlug, () -> resultCommandService.previewAssignmentOmr(examId, count, image));
    }

    @Override
    public ManualGradeResult gradeManualAnswers(String tenantSlug, Long examId, Long studentId, Map<String, String> answers) {
        return withinTenant(tenantSlug, () -> resultCommandService.gradeManualAnswers(examId, studentId, answers));
    }

    @Override
    @Transactional(readOnly = true)
    public List<QuestionGradeData> getQuestionResultsForAssignment(String tenantSlug, Long examResultId) {
        return withinTenant(tenantSlug, () -> {
            if (examResultId == null) {
                return List.of();
            }
            return examResultRepository.findWithQuestionResultsById(examResultId)
                    .map(result -> result.getQuestionResults().stream()
                            .sorted(Comparator.comparing(com.lumie.exam.domain.entity.QuestionResult::getQuestionNumber))
                            .map(questionResult -> {
                                Integer questionNumber = questionResult.getQuestionNumber();
                                Exam exam = result.getExam();
                                return new QuestionGradeData(
                                        questionResult.getId(),
                                        questionNumber,
                                        questionResult.getSelectedChoice(),
                                        questionResult.isCorrect(),
                                        exam.getScoreForQuestion(questionNumber),
                                        questionResult.getEarnedScore(),
                                        exam.getCorrectAnswerForQuestion(questionNumber),
                                        exam.getQuestionType(questionNumber)
                                );
                            })
                            .toList())
                    .orElseGet(List::of);
        });
    }

    private <T> T withinTenant(String tenantSlug, Supplier<T> action) {
        String currentTenant = TenantContextHolder.getTenant();
        if (currentTenant != null && tenantSlug != null && !currentTenant.equals(tenantSlug)) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA,
                    "Tenant context mismatch for exam assignment API");
        }
        return TenantContextHolder.withinContext(tenantSlug, TenantContextHolder.getTenantId(), action);
    }

    private CreateExamRequest toCreateExamRequest(CreateExamData request) {
        return new CreateExamRequest(
                request.name(),
                parseCategory(request.category()),
                parseGradingType(request.gradingType()),
                parseGradeScale(request.gradeScale()),
                request.totalQuestions(),
                request.correctAnswers(),
                request.questionScores(),
                request.questionTypes(),
                request.passScore()
        );
    }

    private ExamAssignmentData toAssignmentData(Exam exam) {
        return new ExamAssignmentData(
                exam.getId(),
                exam.getName(),
                exam.getCategory().name(),
                exam.getGradingType() != null ? exam.getGradingType().name() : null,
                exam.getGradeScale() != null ? exam.getGradeScale().name() : null,
                exam.getTotalQuestions(),
                exam.calculateTotalPossibleScore(),
                exam.getPassScore(),
                IntStream.rangeClosed(1, exam.getTotalQuestions())
                        .mapToObj(questionNumber -> new QuestionMetadata(
                                questionNumber,
                                exam.getScoreForQuestion(questionNumber),
                                exam.getQuestionType(questionNumber)
                        ))
                        .sorted(Comparator.comparing(QuestionMetadata::questionNumber))
                        .toList()
        );
    }

    private ExamCategory parseCategory(String category) {
        return parseEnum(category, ExamCategory.class, "category");
    }

    private GradingType parseGradingType(String gradingType) {
        return parseEnum(gradingType, GradingType.class, "gradingType");
    }

    private GradeScale parseGradeScale(String gradeScale) {
        return parseEnum(gradeScale, GradeScale.class, "gradeScale");
    }

    private <T extends Enum<T>> T parseEnum(String value, Class<T> enumType, String fieldName) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(enumType, value);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA,
                    "Invalid %s: %s".formatted(fieldName, value));
        }
    }
}
