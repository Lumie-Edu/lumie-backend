package com.lumie.exam.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * In-process internal API exposed by exam-svc and consumed by other services.
 */
public interface ExamService {

    Long createExamForAssignment(String tenantSlug, CreateExamData request);

    void deleteExamForAssignment(String tenantSlug, Long examId);

    Optional<ExamAssignmentData> getExamForAssignment(String tenantSlug, Long examId);

    ManualGradeResult gradeManualAnswers(String tenantSlug, Long examId, Long studentId, Map<String, String> answers);

    List<QuestionGradeData> getQuestionResultsForAssignment(String tenantSlug, Long examResultId);

    Map<Long, AssignmentResultData> getResultsForAssignment(String tenantSlug, Long examId);

    List<StudentGradeData> getStudentGradesForAssignment(String tenantSlug, Long examId);

    List<AssistantExamData> searchAssistantExams(String tenantSlug, String keyword);

    AssistantExamMatches findExactAssistantExams(String tenantSlug,String name,List<Long> permissionStudentIds);
    Optional<AssistantExamDescriptor> getAssistantExam(String tenantSlug,Long examId,List<Long> permissionStudentIds);
    /** Metadata for assignment-owned linked exams. Assignment owns access checks. */
    AssistantExamMatches findExactAssistantAssignmentExams(String tenantSlug, String name);
    Optional<AssistantExamDescriptor> getAssistantAssignmentExam(String tenantSlug, Long examId);

    AssistantExamAggregate summarizeAssistantExam(String tenantSlug,Long examId,List<Long> cohortStudentIds,Integer scoreBelow);
    AssistantScoreHistory getAssistantStudentHistory(String tenantSlug,Long studentId,Long examId,int page,int size);
    record AssistantHistoryScore(Long studentId,Long examId,String examName,int score,Integer grade,Boolean passed,String category,String asOf) {}
    record AssistantScoreHistory(List<AssistantHistoryScore> scores,long totalCount,int page,int size,boolean hasMore) {
        public AssistantScoreHistory { scores=List.copyOf(scores); }
    }
    record AssistantExamDescriptor(Long id, String name, String category, String createdAt) {}
    record AssistantExamMatches(List<AssistantExamDescriptor> exams,long totalCount) {
        public AssistantExamMatches { exams=List.copyOf(exams); }
    }
    record AssistantScoreBand(String range,int count,double percentage) {}
    record AssistantExamAggregate(Long examId,long resultCount,Double averageScore,List<AssistantScoreBand> scoreBands,List<Long> studentIds,String asOf) {
        public AssistantExamAggregate { scoreBands=List.copyOf(scoreBands); studentIds=List.copyOf(studentIds); }
    }

    AssistantExamStatisticsData getAssistantExamStatistics(String tenantSlug, Long examId);

    List<AssistantStudentScoreData> getAssistantStudentScores(String tenantSlug, Long examId, Long studentId);

    /**
     * Creates signup defaults in the caller's transaction and tenant context.
     * Implementations must propagate failures so tenant signup can roll back.
     */
    void seedTenantQuestionTypeDefaults(String tenantSlug, Long tenantId, List<String> subjects);

    record AssignmentResultData(Long studentId, Map<String, String> answers,
                                Integer score, Boolean passed, Integer grade) {}

    record StudentGradeData(Long resultId, Long studentId, String phoneNumber, boolean isRegistered,
                            String studentName, int score, int rank, double percentile, Integer grade,
                            String examCategory, Boolean isPassed, String submittedAt) {}

    record AssistantExamData(Long id, String name, String category, String gradingType,
                             String gradeScale, Integer passScore) {}

    record AssistantExamStatisticsData(long resultCount, Double averageScore,
                                       Map<Integer, Long> scoreDistribution, String asOf) {}

    record AssistantStudentScoreData(Long studentId, Integer score, Integer grade,
                                     Boolean passed, String examName, String asOf) {}

    record ExamAssignmentData(
            Long id,
            String name,
            String category,
            String gradingType,
            String gradeScale,
            int totalQuestions,
            int totalPossibleScore,
            Integer passScore,
            List<QuestionMetadata> questions
    ) {
    }

    record CreateExamData(
            String name,
            String category,
            String gradingType,
            String gradeScale,
            Integer totalQuestions,
            Map<String, String> correctAnswers,
            Map<String, Integer> questionScores,
            Map<String, String> questionTypes,
            Integer passScore
    ) {
    }

    record QuestionMetadata(
            Integer questionNumber,
            Integer score,
            String questionType
    ) {
    }

    record ManualGradeResult(
            Long examResultId,
            Long examId,
            Long studentId,
            Integer totalScore,
            Integer totalPossibleScore,
            Integer grade,
            Boolean passed,
            List<QuestionGradeData> questionResults
    ) {
    }

    record QuestionGradeData(
            Long questionResultId,
            Integer questionNumber,
            String selectedChoice,
            Boolean correct,
            Integer score,
            Integer earnedScore,
            String correctAnswer,
            String questionType
    ) {
    }
}
