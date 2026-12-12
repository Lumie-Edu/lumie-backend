package com.lumie.exam.application.dto.response;

import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.OmrSubmission;
import com.lumie.exam.domain.entity.OmrSubmissionQuestion;
import com.lumie.exam.domain.vo.OmrGradingStatus;
import com.lumie.exam.domain.vo.OmrReconciliationStatus;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class OmrResponseMappingTest {

    private static final Instant CREATED_AT = Instant.parse("2026-08-05T12:00:00Z");

    @Test
    void unprojectedSubmissionOmitsOfficialResultDetailsFromBothResponseTypes() {
        OmrSubmission submission = submission(false, false, List.of());

        OmrJobSubmissionResponse jobResponse = OmrJobSubmissionResponse.from(submission, "학생", false);
        OmrSubmissionResponse submissionResponse = OmrSubmissionResponse.from(submission, "학생", false);

        assertThat(jobResponse.isOfficial()).isFalse();
        assertThat(jobResponse.score()).isNull();
        assertThat(jobResponse.grade()).isNull();
        assertThat(jobResponse.questions()).isNull();
        assertThat(submissionResponse.isOfficial()).isFalse();
        assertThat(submissionResponse.score()).isNull();
        assertThat(submissionResponse.grade()).isNull();
        assertThat(submissionResponse.questions()).isNull();
    }

    @Test
    void officialGradedSubmissionIncludesQuestionDetailsInBothResponseTypes() {
        OmrSubmissionQuestion question = question();
        OmrSubmission submission = submission(true, false, List.of(question));

        OmrJobSubmissionResponse jobResponse = OmrJobSubmissionResponse.from(submission, "학생", true);
        OmrSubmissionResponse submissionResponse = OmrSubmissionResponse.from(submission, "학생", true);

        assertThat(jobResponse.isOfficial()).isTrue();
        assertThat(jobResponse.score()).isEqualTo(88);
        assertThat(jobResponse.grade()).isEqualTo(3);
        assertThat(jobResponse.questions()).containsExactly(
                new OmrJobSubmissionResponse.Question(1, "2", "2", 5, 5, "CHOICE"));
        assertThat(submissionResponse.isOfficial()).isTrue();
        assertThat(submissionResponse.score()).isEqualTo(88);
        assertThat(submissionResponse.grade()).isEqualTo(3);
        assertThat(submissionResponse.questions()).containsExactly(
                new OmrSubmissionResponse.Question(1, "2", "2", 5, 5, "CHOICE"));
    }

    @Test
    void officialPassFailSubmissionKeepsScoreAndOmitsNumericGrade() {
        OmrSubmission submission = submission(true, true, List.of());

        OmrJobSubmissionResponse jobResponse = OmrJobSubmissionResponse.from(submission, "학생", true);
        OmrSubmissionResponse submissionResponse = OmrSubmissionResponse.from(submission, "학생", true);

        assertThat(jobResponse.score()).isEqualTo(88);
        assertThat(jobResponse.grade()).isNull();
        assertThat(jobResponse.questions()).isEmpty();
        assertThat(submissionResponse.score()).isEqualTo(88);
        assertThat(submissionResponse.grade()).isNull();
        assertThat(submissionResponse.questions()).isEmpty();
    }

    private static OmrSubmission submission(
            boolean official,
            boolean passFail,
            List<OmrSubmissionQuestion> questions
    ) {
        OmrSubmission submission = mock(OmrSubmission.class);
        Exam exam = mock(Exam.class);
        given(submission.getId()).willReturn(10L);
        given(submission.getExam()).willReturn(exam);
        given(exam.getId()).willReturn(1L);
        given(submission.getJobId()).willReturn(100L);
        given(submission.getImageIndex()).willReturn(0);
        given(submission.getEffectivePhoneNumber()).willReturn("01012345678");
        given(submission.getOcrPhoneNumber()).willReturn("01012345678");
        given(submission.getReconciliationPhoneNumber()).willReturn(null);
        given(submission.getMatchedStudentId()).willReturn(7L);
        given(submission.getGradingStatus()).willReturn(OmrGradingStatus.SUCCEEDED);
        given(submission.getReconciliationStatus()).willReturn(OmrReconciliationStatus.MATCHED);
        given(submission.getReconciliationReason()).willReturn(null);
        given(submission.getOmrImageKey()).willReturn("omr/submission.png");
        given(submission.getCreatedAt()).willReturn(CREATED_AT);
        if (official) {
            given(submission.getTotalScore()).willReturn(88);
            given(exam.isPassFail()).willReturn(passFail);
            if (!passFail) {
                given(submission.getGrade()).willReturn(3);
            }
            given(submission.getQuestions()).willReturn(questions);
        }
        return submission;
    }

    private static OmrSubmissionQuestion question() {
        OmrSubmissionQuestion question = mock(OmrSubmissionQuestion.class);
        given(question.getQuestionNumber()).willReturn(1);
        given(question.getStudentAnswer()).willReturn("2");
        given(question.getCorrectAnswer()).willReturn("2");
        given(question.getMaxScore()).willReturn(5);
        given(question.getEarnedScore()).willReturn(5);
        given(question.getQuestionType()).willReturn("CHOICE");
        return question;
    }
}
