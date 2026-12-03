package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.application.port.out.ChatbotConversationPersistencePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import java.time.Instant;
import java.util.Optional;
import com.lumie.common.paging.PageResult;
import com.lumie.common.adapter.paging.SpringPaging;
import com.lumie.common.paging.PageQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ChatbotConversationPersistenceAdapter implements ChatbotConversationPersistencePort {
    private final ChatbotConversationJpaRepository repository;
    @Override public Optional<ChatbotConversation> findByIdAndOwnerId(Long id,Long ownerId) { return repository.findByIdAndOwnerId(id,ownerId); }
    @Override public Optional<ChatbotConversation> findByIdAndOwnerIdForUpdate(Long id,Long ownerId) { return repository.findByIdAndOwnerIdForUpdate(id,ownerId); }
    @Override public Optional<ChatbotConversation> findByOwnerIdAndCreationKey(Long ownerId,String creationKey) { return repository.findByOwnerIdAndCreationKey(ownerId,creationKey); }
    @Override public PageResult<ChatbotConversation> findAllByOwnerIdAndExpiresAtAfterOrderByUpdatedAtDesc(Long ownerId,Instant now,PageQuery pageable) { return SpringPaging.from(repository.findAllByOwnerIdAndExpiresAtAfterOrderByUpdatedAtDesc(ownerId,now, SpringPaging.toPageable(pageable))); }
    @Override public ChatbotConversation saveAndFlush(ChatbotConversation conversation) { return repository.saveAndFlush(conversation); }
    @Override public void delete(ChatbotConversation conversation) { repository.delete(conversation); }
}
