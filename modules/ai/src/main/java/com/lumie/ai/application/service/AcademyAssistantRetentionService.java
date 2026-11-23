package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.persistence.AcademyAssistantConversationJpaRepository;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AcademyAssistantRetentionService {

    private final AcademyAssistantConversationJpaRepository conversations;

    @Transactional
    public long deleteExpired(Instant now) {
        return conversations.deleteByExpiresAtBefore(now);
    }
}
