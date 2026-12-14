package com.lumie.exam.application.service;

import com.lumie.exam.application.port.out.OmrTemplateAnalysisJobPersistencePort;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.OmrTemplateAnalysisJob;
import com.lumie.exam.domain.entity.OmrTemplateRegistration;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class OmrTemplateTimeoutTest {
    @Test
    void stalePendingJobFailsAndMakesCurrentRegistrationRetryable() {
        var registration = OmrTemplateRegistration.create(mock(Exam.class));
        long generation = registration.beginAnalysis("source", "a".repeat(64));
        var job = OmrTemplateAnalysisJob.create(registration, "academy", generation, "source", "a".repeat(64), "key");
        var jobs = mock(OmrTemplateAnalysisJobPersistencePort.class);
        Instant cutoff = Instant.now();
        when(jobs.findStaleForUpdate(cutoff)).thenReturn(List.of(job));
        assertThat(new OmrTemplateTimeoutService(jobs).failStale(cutoff)).isEqualTo(1);
        assertThat(job.getStatus()).isEqualTo("FAILED");
        assertThat(registration.getStatus()).isEqualTo("FAILED");
    }

    @Test
    void staleOldGenerationCannotFailNewerAnalysis() {
        var registration = OmrTemplateRegistration.create(mock(Exam.class));
        long generation = registration.beginAnalysis("old", "a".repeat(64));
        var job = OmrTemplateAnalysisJob.create(registration, "academy", generation, "old", "a".repeat(64), "key");
        registration.failAnalysis(generation, "a".repeat(64));
        registration.beginAnalysis("new", "b".repeat(64));
        var jobs = mock(OmrTemplateAnalysisJobPersistencePort.class);
        Instant cutoff = Instant.now();
        when(jobs.findStaleForUpdate(cutoff)).thenReturn(List.of(job));
        new OmrTemplateTimeoutService(jobs).failStale(cutoff);
        assertThat(job.getStatus()).isEqualTo("FAILED");
        assertThat(registration.getStatus()).isEqualTo("ANALYZING");
    }
}
