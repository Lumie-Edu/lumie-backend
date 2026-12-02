package com.lumie.ai.adapter.out.academy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.ai.domain.exception.AiException;
import java.util.List;
import org.junit.jupiter.api.Test;

class SemanticScheduleReaderTest {
    private final SemanticScheduleReader reader = new SemanticScheduleReader();
    private final AccessScope instructor = new AccessScope(1L, 2L, "INSTRUCTOR", List.of(), List.of(), true);

    @Test
    void describesMissingDetailsWithoutCreatingAJobOrNeedingBusinessDomainData() {
        var query = new SemanticQuery.SchedulePolicy();
        var result = reader.read(plan(query, reader.prepare(query, 0, instructor, null).population()), instructor);
        assertThat(query).isInstanceOf(SemanticQuery.PrincipalScoped.class);
        assertThat(reader.render(result)).contains("요일", "시간", "알림 내용", "이 대화");
        assertThat(result.resources()).isEmpty();
    }

    @Test
    void typedPreviewIsExplicitlyUnconfirmedAndUnauthorizedActorsCannotPreview() {
        var query = new SemanticQuery.SchedulePreview(1, 9, 30, "교실을 확인해요");
        var material = reader.prepare(query, 0, instructor, null);
        assertThat(material.resolution()).isEqualTo(Resolution.READY);
        var result = reader.read(plan(query, material.population()), instructor);
        assertThat(reader.render(result)).contains("월요일", "09:30", "교실을 확인해요", "등록하려면");
        var student = new AccessScope(1L, 3L, "STUDENT", List.of(), List.of(), true);
        assertThat(reader.prepare(query, 0, student, null).resolution()).isEqualTo(Resolution.LIMITED);
    }

    @Test
    void redactedAuthorizationCopyIsNotACompletePreviewRequest() {
        assertThatExceptionOfType(AiException.class)
                .isThrownBy(() -> reader.prepare(new SemanticQuery.SchedulePreview(null, null, null, null),
                        0, instructor, null));
    }

    private ResolvedPlan plan(SemanticQuery query, String population) {
        var plan = mock(ResolvedPlan.class);
        when(plan.query()).thenReturn(query);
        when(plan.population()).thenReturn(population);
        when(plan.resources()).thenReturn(List.of());
        return plan;
    }
}
