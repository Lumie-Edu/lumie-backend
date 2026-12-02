package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Identified;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.dto.response.SemanticExecution.Values;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public class SemanticScheduleReader implements SemanticDomainReader {
    private static final String POPULATION = "assistant_weekly_reminders";

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof SemanticQuery.ScheduleInputDraft || query instanceof SemanticQuery.SchedulePreview
                || query instanceof SemanticQuery.SchedulePolicy;
    }


    @Override
    public Class<? extends Values> valueType(SemanticQuery query) {
        return Identified.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!authorizeCanonical(query, POPULATION, List.of(), scope)) return Material.limited(null);
        if (query instanceof SemanticQuery.SchedulePreview preview && preview.text() == null) {
            throw new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID);
        }
        return Material.ready(POPULATION, List.of());
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population, List<CanonicalReference> references,
                                      AccessScope scope) {
        return supports(query) && POPULATION.equals(population) && references.isEmpty()
                && List.of("OWNER", "MANAGER", "INSTRUCTOR").contains(scope.role());
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        return false;
    }

    @Override
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope)) throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        var query = plan.query();
        Identified values;
        if (query instanceof SemanticQuery.SchedulePreview preview && preview.text() != null) {
            var day = DayOfWeek.of(preview.dayOfWeek()).getDisplayName(TextStyle.FULL, Locale.KOREAN);
            var time = LocalTime.of(preview.hour(), preview.minute()).toString();
            values = new Identified("매주 " + day + " " + time + " (한국 시간)", "weekly_reminder_preview",
                    List.of(preview.text()));
        } else if (query instanceof SemanticQuery.SchedulePolicy) {
            values = new Identified("주간 대화 알림", "weekly_reminder_policy", List.of());
        } else {
            throw new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID);
        }
        return new Result(query.metric(), query, plan.population(), plan.resources(), values, scope, Instant.now(), true);
    }

    @Override
    public String render(Result result) {
        if (result.values() instanceof Identified value) {
            if (result.query() instanceof SemanticQuery.SchedulePreview && value.details().size() == 1
                    && "weekly_reminder_preview".equals(value.category())) {
                return "예약 미리보기: " + value.name() + "\n알림 내용: " + value.details().getFirst()
                        + "\n등록하려면 이 대화에서 받을 알림의 예약을 별도로 확인해 주세요.";
            }
            if (result.query() instanceof SemanticQuery.SchedulePolicy && "weekly_reminder_policy".equals(value.category())) {
                return "이 대화에서 매주 알림을 받을 수 있습니다. 요일, 한국 시간 기준 시각, 알림 내용을 알려 주세요. 대화가 만료되거나 삭제되면 알림도 종료됩니다.";
            }
        }
        throw new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH);
    }
}
