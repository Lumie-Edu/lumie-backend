package com.lumie.content.adapter.in.internal;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.content.api.AnnouncementPublicationService;
import com.lumie.content.application.service.AnnouncementCommandService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class AnnouncementPublicationAdapter implements AnnouncementPublicationService {
    private final AnnouncementCommandService commands;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public long publishClassNotice(long classId, String title, String content) {
        TenantContextHolder.getRequiredTenantId();
        return commands.publishClassNotice(classId, title, content);
    }
}
