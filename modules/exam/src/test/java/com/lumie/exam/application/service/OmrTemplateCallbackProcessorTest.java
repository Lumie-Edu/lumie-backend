package com.lumie.exam.application.service;

import com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback;
import com.lumie.exam.application.port.out.OmrTemplateAnalysisJobPersistencePort;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.OmrTemplateAnalysisJob;
import com.lumie.exam.domain.entity.OmrTemplateRegistration;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OmrTemplateCallbackProcessorTest {
    @Test
    void acceptsValidUnconfirmedWorkerDraftOnlyOnce() {
        Exam exam = mock(Exam.class);
        when(exam.getId()).thenReturn(42L);
        var registration = OmrTemplateRegistration.create(exam);
        long generation = registration.beginAnalysis("academy/source", "a".repeat(64));
        var job = OmrTemplateAnalysisJob.create(registration, "academy-a", generation,
                "academy/source", "a".repeat(64), "request-one");
        var repository = mock(OmrTemplateAnalysisJobPersistencePort.class);
        when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(job));
        var processor = new OmrTemplateCallbackProcessor(new OmrTemplateCallbackProcessor.Tx(repository), null);
        var workerDraft = new OmrTemplateAnalysisCallback.WorkerDraft(100, 100, false, null, null,
                List.of(new OmrTemplateAnalysisCallback.WorkerCell("objective", 30, 50, "1", 1, null, null, null, null)), List.of(0.1, 0.2, 0.4, 0.3), true);
        var callback = new OmrTemplateAnalysisCallback(1L, 42L, "academy-a", "a".repeat(64), 1, true, workerDraft, null);

        assertThat(processor.process(callback)).isTrue();
        assertThat(registration.getDraftDocument().cells()).hasSize(1);
        assertThat(registration.getDraftDocument().nameBox().left()).isEqualTo(0.1);
        assertThat(registration.getDraftSourceKey()).isEqualTo("academy/source");
        assertThat(processor.process(callback)).isFalse();
    }

    @Test
    void rejectsStaleOrWrongTenantCallbacksWithoutMutatingDraft() {
        Exam exam = mock(Exam.class);
        when(exam.getId()).thenReturn(42L);
        var registration = OmrTemplateRegistration.create(exam);
        long generation = registration.beginAnalysis("academy/source", "a".repeat(64));
        var job = OmrTemplateAnalysisJob.create(registration, "academy-a", generation,
                "academy/source", "a".repeat(64), "request-one");
        var repository = mock(OmrTemplateAnalysisJobPersistencePort.class);
        when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(job));
        var processor = new OmrTemplateCallbackProcessor(new OmrTemplateCallbackProcessor.Tx(repository), null);
        var callback = new OmrTemplateAnalysisCallback(1L, 42L, "academy-b", "a".repeat(64), 1, false, null, "FAILED");

        assertThat(processor.process(callback)).isFalse();
        assertThat(registration.getDraftDocument()).isNull();
        assertThat(job.getStatus()).isEqualTo("PENDING");
    }
    @Test
    void missingSuccessFlagCannotMarkAnActiveJobFailed() {
        Exam exam = mock(Exam.class);
        when(exam.getId()).thenReturn(42L);
        var registration = OmrTemplateRegistration.create(exam);
        long generation = registration.beginAnalysis("academy/source", "a".repeat(64));
        var job = OmrTemplateAnalysisJob.create(registration, "academy-a", generation,
                "academy/source", "a".repeat(64), "request-one");
        var repository = mock(OmrTemplateAnalysisJobPersistencePort.class);
        when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(job));
        var callback = new OmrTemplateAnalysisCallback(1L, 42L, "academy-a", "a".repeat(64), 1, null, null, null);
        assertThat(new OmrTemplateCallbackProcessor(new OmrTemplateCallbackProcessor.Tx(repository), null).process(callback)).isFalse();
        assertThat(job.getStatus()).isEqualTo("PENDING");
    }

    @Test
    void rejectsIncompleteAndMismatchedCallbacksWithoutConsumingTheJob() {
        var exam = mock(Exam.class);
        when(exam.getId()).thenReturn(42L);
        var registration = OmrTemplateRegistration.create(exam);
        String digest = "a".repeat(64);
        var job = OmrTemplateAnalysisJob.create(registration, "academy-a",
                registration.beginAnalysis("original", digest), "original", digest, "request");
        var repository = mock(OmrTemplateAnalysisJobPersistencePort.class);
        when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(job));
        var processor = new OmrTemplateCallbackProcessor(new OmrTemplateCallbackProcessor.Tx(repository), null);
        assertThat(processor.process(null)).isFalse();
        for (var callback : List.of(
                new OmrTemplateAnalysisCallback(null, 42L, "academy-a", digest, 1, false, null, null),
                new OmrTemplateAnalysisCallback(1L, null, "academy-a", digest, 1, false, null, null),
                new OmrTemplateAnalysisCallback(1L, 42L, "academy-a", digest, 2, false, null, null),
                new OmrTemplateAnalysisCallback(2L, 42L, "academy-a", digest, 1, false, null, null),
                new OmrTemplateAnalysisCallback(1L, 42L, "academy-a", "b".repeat(64), 1, false, null, null),
                new OmrTemplateAnalysisCallback(1L, 43L, "academy-a", digest, 1, false, null, null),
                new OmrTemplateAnalysisCallback(1L, 42L, "academy-a", digest, 1, true, null, null))) {
            assertThat(processor.process(callback)).isFalse();
            assertThat(job.getStatus()).isEqualTo("PENDING");
            assertThat(registration.getStatus()).isEqualTo("ANALYZING");
        }

        assertThat(processor.process(new OmrTemplateAnalysisCallback(
                1L, 42L, "academy-a", digest, 1, false, null, "FAILED"))).isTrue();
        assertThat(job.getStatus()).isEqualTo("FAILED");
        assertThat(registration.getStatus()).isEqualTo("FAILED");
    }

}
