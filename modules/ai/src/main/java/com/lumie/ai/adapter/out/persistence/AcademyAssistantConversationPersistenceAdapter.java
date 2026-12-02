package com.lumie.ai.adapter.out.persistence;

import com.lumie.ai.application.port.out.AcademyAssistantConversationPersistencePort;
import com.lumie.ai.domain.entity.AcademyAssistantConversation;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class AcademyAssistantConversationPersistenceAdapter implements AcademyAssistantConversationPersistencePort {
    private final AcademyAssistantConversationJpaRepository repository;
    @Override public Optional<AcademyAssistantConversation> findByIdAndOwnerId(Long id,Long ownerId) { return repository.findByIdAndOwnerId(id,ownerId); }
    @Override public Optional<AcademyAssistantConversation> findByIdAndOwnerIdForUpdate(Long id,Long ownerId) { return repository.findByIdAndOwnerIdForUpdate(id,ownerId); }
    @Override public Optional<AcademyAssistantConversation> findByOwnerIdAndCreationKey(Long ownerId,String creationKey) { return repository.findByOwnerIdAndCreationKey(ownerId,creationKey); }
    @Override public Page<AcademyAssistantConversation> findAllByOwnerIdAndExpiresAtAfterOrderByUpdatedAtDesc(Long ownerId,Instant now,Pageable pageable) { return repository.findAllByOwnerIdAndExpiresAtAfterOrderByUpdatedAtDesc(ownerId,now,pageable); }
    @Override public AcademyAssistantConversation saveAndFlush(AcademyAssistantConversation conversation) { return repository.saveAndFlush(conversation); }
    @Override public void delete(AcademyAssistantConversation conversation) { repository.delete(conversation); }
}
