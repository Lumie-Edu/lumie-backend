package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.application.port.out.OmrSubmissionPersistencePort;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.OmrSubmission;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.domain.vo.OmrHandwritingSuggestions;
import com.lumie.exam.domain.vo.OmrHandwritingSuggestions.Match;
import com.lumie.exam.domain.vo.OmrHandwritingSuggestions.Status;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OmrHandwritingPersistenceTest {
    private static final String KEY = "academy/omr/submissions/3.png";
    private static final OmrHandwritingRequestedEvent EVENT =
            new OmrHandwritingRequestedEvent("academy", 1L, 2L, 3L, 4L, 0);
    private static final OmrHandwritingSuggestions FOUND =
            new OmrHandwritingSuggestions(Status.READY, List.of(new Match(8L, true, false)));

    private final OmrSubmissionPersistencePort repository = mock(OmrSubmissionPersistencePort.class);
    private final OmrSubmissionService.Tx tx = new OmrSubmissionService.Tx(repository);

    @Test
    void readsOnlyEligiblePendingImagesAndPreservesTheFirstCompletedResult() {
        OmrSubmission submission = submission();
        assertThat(tx.loadHandwritingImageKey(2L, 3L)).isNull();
        assertThat(tx.loadHandwritingSuggestions(2L, 3L).status()).isEqualTo(Status.NOT_REQUESTED);
        submission.requestHandwritingSuggestions();
        assertThat(submission.getHandwritingSuggestions()).isNull();

        submission.complete(null, 50, null, KEY, List.of());
        submission.markUnmatched("PHONE_NOT_DETECTED");
        assertThat(tx.loadHandwritingImageKey(2L, 3L)).isNull();
        assertThat(tx.loadHandwritingSuggestions(2L, 3L).status()).isEqualTo(Status.NOT_REQUESTED);
        tx.completeHandwriting(EVENT, FOUND);
        assertThat(submission.getHandwritingSuggestions()).isNull();

        submission.requestHandwritingSuggestions();
        assertThat(tx.loadHandwritingImageKey(2L, 3L)).isEqualTo(KEY);
        assertThat(tx.loadHandwritingSuggestions(2L, 3L).status()).isEqualTo(Status.PENDING);
        tx.completeHandwriting(EVENT, FOUND);
        submission.requestHandwritingSuggestions();
        tx.completeHandwriting(EVENT, new OmrHandwritingSuggestions(Status.UNAVAILABLE, List.of()));
        assertThat(tx.loadHandwritingImageKey(2L, 3L)).isNull();
        assertThat(tx.loadHandwritingSuggestions(2L, 3L)).isEqualTo(FOUND);
    }

    @Test
    void aLateCandidateCannotChangeAReconciledSubmission() {
        OmrSubmission submission = submission();
        submission.complete(null, 50, null, KEY, List.of());
        submission.markUnmatched("PHONE_NOT_DETECTED");
        submission.requestHandwritingSuggestions();

        submission.markMatched(15L);
        tx.completeHandwriting(EVENT, FOUND);

        assertThat(tx.loadHandwritingSuggestions(2L, 3L).status()).isEqualTo(Status.NOT_REQUESTED);
        assertThat(submission.getMatchedStudentId()).isEqualTo(15L);
        assertThat(submission.getHandwritingSuggestions().status()).isEqualTo(Status.PENDING);
    }

    @Test
    void ignoresMismatchedEventAndRejectsForeignExamOrMissingImage() {
        OmrSubmission submission = submission();
        submission.complete(null, 50, null, null, List.of());
        submission.markUnmatched("PHONE_NOT_DETECTED");
        submission.requestHandwritingSuggestions();

        assertThatThrownBy(() -> tx.loadHandwritingImageKey(2L, 3L))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.OMR_IMAGE_NOT_FOUND));
        assertThatThrownBy(() -> tx.loadHandwritingSuggestions(77L, 3L))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.RESULT_NOT_FOUND));
        tx.completeHandwriting(new OmrHandwritingRequestedEvent("academy", 1L, 77L, 3L, 4L, 0), FOUND);
        tx.completeHandwriting(new OmrHandwritingRequestedEvent("academy", 1L, 2L, 99L, 4L, 0), FOUND);
        assertThat(submission.getHandwritingSuggestions().status()).isEqualTo(Status.PENDING);
    }

    private OmrSubmission submission() {
        Exam exam = mock(Exam.class);
        when(exam.getId()).thenReturn(2L);
        var submission = OmrSubmission.pending(exam, 4L, 0, "tmp/sheet.png", Instant.EPOCH);
        ReflectionTestUtils.setField(submission, "id", 3L);
        when(repository.findById(3L)).thenReturn(Optional.of(submission));
        when(repository.findByJobIdAndImageIndexForUpdate(4L, 0)).thenReturn(Optional.of(submission));
        return submission;
    }
}
