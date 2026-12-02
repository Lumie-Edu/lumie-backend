package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Identified;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class SemanticRequestScopeReader implements SemanticDomainReader {
    private static final List<String> ROLES = List.of("OWNER", "MANAGER", "INSTRUCTOR");

    @Override
    public Set<Class<? extends SemanticQuery>> queryTypes() {
        return Set.of(SemanticQuery.SummaryScopeRequirements.class, SemanticQuery.WeeklyAnalysisRequirements.class);
    }

    @Override
    public Class<Identified> valueType(SemanticQuery query) {
        return Identified.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        return authorizeCanonical(query, population(query), List.of(), scope)
                ? Material.ready(population(query), List.of()) : Material.limited(null);
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population, List<CanonicalReference> references,
            AccessScope scope) {
        return supports(query) && population(query).equals(population) && references.isEmpty()
                && ROLES.contains(scope.role());
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        return false;
    }

    @Override
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope)) throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        var query = plan.query();
        var value = query instanceof SemanticQuery.WeeklyAnalysisRequirements weekly
                ? new Identified(weekday(weekly.dayOfWeek()), population(query),
                        List.of("분석 대상", "실행 시각", "전달 채널"))
                : new Identified("성적과 과제 제출 현황", population(query),
                        List.of("성적 조회 대상", "제출 현황을 확인할 과제", "조회 기간"));
        return new Result(query.metric(), query, population(query), List.of(), value, scope, Instant.now(), true);
    }

    @Override
    public String render(Result result) {
        if (result.query() instanceof SemanticQuery.WeeklyAnalysisRequirements weekly) {
            return "매주 " + weekday(weekly.dayOfWeek()) + " 성적 분석 요청입니다. "
                    + "현재 예약은 대화 내 고정 알림을 지원합니다. 성적을 자동으로 분석해 전달하는 예약은 연결되어 있지 않아 "
                    + "등록하지 않았습니다. 필요한 정보는 분석할 시험·학생 또는 반, 실행 시각과 전달 채널입니다.";
        }
        return """
                성적과 과제 제출 현황을 함께 확인하려면 다음 정보를 알려 주세요.
                • 성적을 볼 학생 이름, 반 이름 또는 시험 이름
                • 제출률이나 제출 현황을 볼 과제 이름
                • ‘최근’이 어느 날짜부터 어느 날짜까지인지""";
    }

    private static String weekday(int day) {
        return DayOfWeek.of(day).getDisplayName(TextStyle.FULL, Locale.KOREAN);
    }

    private static String population(SemanticQuery query) {
        if (query instanceof SemanticQuery.WeeklyAnalysisRequirements) return "weekly_analysis_requirements";
        if (query instanceof SemanticQuery.SummaryScopeRequirements) return "summary_scope_requirements";
        throw new AiException(AiErrorCode.INVALID_TOOL);
    }
}
