package com.lumie.exam.domain.entity;

import com.lumie.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class OmrTemplateAnalysisJobTest {
    @Test
    void jobKeepsTenantSourceAndGenerationForAnImmutableAnalysisAttempt() {
        var registration = OmrTemplateRegistration.create(mock(Exam.class));
        long generation = registration.beginAnalysis("academy/source", "a".repeat(64));
        var job = OmrTemplateAnalysisJob.create(registration, "academy-a", generation,
                "academy/source", "a".repeat(64), "request-one");
        assertThat(job.getTenantSlug()).isEqualTo("academy-a");
        assertThat(job.getSourceDigest()).isEqualTo("a".repeat(64));
        assertThat(job.getGeneration()).isEqualTo(generation);
        assertThat(job.getStatus()).isEqualTo("PENDING");
    }

    @Test
    void terminalJobIgnoresDuplicateCallbacks() {
        var registration = OmrTemplateRegistration.create(mock(Exam.class));
        long generation = registration.beginAnalysis("academy/source", "a".repeat(64));
        var job = OmrTemplateAnalysisJob.create(registration, "academy-a", generation,
                "academy/source", "a".repeat(64), "request-one");
        assertThat(job.complete()).isTrue();
        assertThat(job.complete()).isFalse();
        assertThat(job.fail()).isFalse();
    }

    @Test
    void rejectsMissingTenantOrInvalidSource() {
        var registration = OmrTemplateRegistration.create(mock(Exam.class));
        assertThatThrownBy(() -> OmrTemplateAnalysisJob.create(registration, "", 1,
                "academy/source", "a".repeat(64), "request-one")).isInstanceOf(BusinessException.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("invalidJobRequests")
    void failsClosedForEachInvalidJobParameter(boolean omitRegistration, String tenant, long generation,
                                               String key, String digest, String requestKey) {
        var registration = omitRegistration ? null : OmrTemplateRegistration.createLibraryForm("양식");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> OmrTemplateAnalysisJob.create(
                registration, tenant, generation, key, digest, requestKey))
                .isInstanceOf(com.lumie.common.exception.BusinessException.class);
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> invalidJobRequests() {
        String digest = "a".repeat(64);
        return java.util.stream.Stream.of(
                org.junit.jupiter.params.provider.Arguments.of(true, "tenant", 1, "key", digest, "request"),
                org.junit.jupiter.params.provider.Arguments.of(false, null, 1, "key", digest, "request"),
                org.junit.jupiter.params.provider.Arguments.of(false, " ", 1, "key", digest, "request"),
                org.junit.jupiter.params.provider.Arguments.of(false, "t".repeat(101), 1, "key", digest, "request"),
                org.junit.jupiter.params.provider.Arguments.of(false, "tenant", 0, "key", digest, "request"),
                org.junit.jupiter.params.provider.Arguments.of(false, "tenant", 1, null, digest, "request"),
                org.junit.jupiter.params.provider.Arguments.of(false, "tenant", 1, " ", digest, "request"),
                org.junit.jupiter.params.provider.Arguments.of(false, "tenant", 1, "k".repeat(501), digest, "request"),
                org.junit.jupiter.params.provider.Arguments.of(false, "tenant", 1, "key", null, "request"),
                org.junit.jupiter.params.provider.Arguments.of(false, "tenant", 1, "key", "bad", "request"),
                org.junit.jupiter.params.provider.Arguments.of(false, "tenant", 1, "key", digest, null),
                org.junit.jupiter.params.provider.Arguments.of(false, "tenant", 1, "key", digest, " "),
                org.junit.jupiter.params.provider.Arguments.of(false, "tenant", 1, "key", digest, "r".repeat(101))
        );
    }

}
