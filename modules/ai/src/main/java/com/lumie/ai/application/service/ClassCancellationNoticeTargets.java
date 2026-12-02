package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.response.SemanticExecution.ClassCancellationNoticeEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassCancellationNoticeOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassCancellationNoticeTarget;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.tenant.TenantContextHolder;
import java.time.Instant;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ClassCancellationNoticeTargets {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final ClassService classes;

    public ClassCancellationNoticeEvidence resolve(String className, Instant now) {
        var matches = classes.findExactAssistantClasses(TenantContextHolder.getRequiredTenant(), className, null);
        if (matches.totalCount() != 1 || matches.classes().size() != 1) {
            return new ClassCancellationNoticeEvidence(matches.totalCount() == 0
                    ? ClassCancellationNoticeOutcome.NOT_FOUND : ClassCancellationNoticeOutcome.AMBIGUOUS,
                    className, null, null);
        }
        var classroom = matches.classes().getFirst();
        var date = now.atZone(SEOUL).toLocalDate().plusDays(1);
        String title = classroom.name() + " 휴강 안내";
        String content = date + " " + classroom.name() + " 수업은 휴강입니다.";
        return new ClassCancellationNoticeEvidence(ClassCancellationNoticeOutcome.READY, classroom.name(), date,
                new ClassCancellationNoticeTarget(classroom.id(), classroom.name(), date, title, content));
    }
}
