package com.lumie.file.adapter.in.internal;

import com.lumie.file.api.FileObjectKeyFactory;
import com.lumie.file.application.port.out.StoragePort;
import com.lumie.file.application.port.out.FileStorageOperationPersistencePort;
import com.lumie.file.application.service.TemporaryUploadPolicy;
import com.lumie.file.api.TemporaryAttachment;
import com.lumie.file.api.PreparedTemporaryFile;
import com.lumie.file.api.PreparedUploadSession;
import com.lumie.file.domain.exception.FileErrorCode;
import com.lumie.file.domain.entity.FileMetadata;
import com.lumie.file.domain.entity.FileStorageOperation;
import com.lumie.common.exception.BusinessException;
import com.lumie.file.application.port.out.FileMetadataPersistencePort;
import com.lumie.file.domain.vo.EntityType;
import com.lumie.file.api.FileService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.time.Duration;
import java.time.Instant;
import com.lumie.file.application.service.UploadSessionService;
import com.lumie.file.application.service.UploadSessionStateService;
import com.lumie.file.domain.entity.FileUploadSession;
import com.lumie.file.domain.vo.UploadSessionStatus;
import jakarta.inject.Inject;
import lombok.RequiredArgsConstructor;

@Slf4j
@Component
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class FileServiceAdapter implements FileService {

    private static final int MAX_ATTACHMENTS = 5;
    private static final Duration TEMPORARY_SOURCE_SAFETY_WINDOW = Duration.ofHours(22);

    private final FileMetadataPersistencePort fileMetadataRepository;
    private final StoragePort storagePort;
    private final FileStorageOperationPersistencePort operationPersistencePort;
    private final UploadSessionService uploadSessionService;
    private final UploadSessionStateService uploadSessionStateService;

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<UUID> findOmrTemplateFileId(Long examId, String objectKey) {
        return fileMetadataRepository.findByEntityTypeAndEntityId(EntityType.OMR, examId).stream()
                .filter(file -> file.isReady() && Objects.equals(file.getObjectKey(), objectKey))
                .map(FileMetadata::getId).findFirst();
    }

    @Override
    @Transactional
    public UUID registerOmrTemplateFile(Long examId, String objectKey, String contentType, long size) {
        String tenant = com.lumie.common.tenant.TenantContextHolder.toStorageTenantId(
                com.lumie.common.tenant.TenantContextHolder.getRequiredTenant());
        if (examId == null || examId < 1 || objectKey == null
                || !objectKey.startsWith(tenant + "/omr/templates/" + examId + "/")
                || !("image/png".equals(contentType) || "image/jpeg".equals(contentType))
                || size < 1 || size > 5 * 1024 * 1024) {
            throw new BusinessException(FileErrorCode.INVALID_FILE_DATA);
        }
        return findOmrTemplateFileId(examId, objectKey).orElseGet(() -> {
            var file = FileMetadata.create(EntityType.OMR, examId,
                    "image/png".equals(contentType) ? "image.png" : "image.jpg",
                    contentType, size, objectKey, null);
            file.markReady();
            return fileMetadataRepository.save(file).getId();
        });
    }

    /** Compatibility constructor for isolated legacy adapter fixtures. */
    public FileServiceAdapter(FileMetadataPersistencePort fileMetadataRepository, StoragePort storagePort,
                              FileStorageOperationPersistencePort operationPersistencePort) {
        this(fileMetadataRepository, storagePort, operationPersistencePort, null, null);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<PreparedUploadSession> prepareUploadSessions(String entityType, List<UUID> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) return List.of();
        EntityType type = parseEntityType(entityType);
        if (sessionIds.size() > MAX_ATTACHMENTS || sessionIds.stream().distinct().count() != sessionIds.size()) {
            throw new BusinessException(FileErrorCode.INVALID_FILE_DATA);
        }
        List<PreparedUploadSession> prepared = new ArrayList<>();
        for (UUID sessionId : sessionIds) {
            uploadSessionService.complete(sessionId);
            FileUploadSession session = uploadSessionStateService.findAuthorized(sessionId);
            if (session.getEntityType() != type || session.getStatus() != UploadSessionStatus.UPLOADED) {
                throw new BusinessException(FileErrorCode.UPLOAD_SESSION_INVALID);
            }
            prepared.add(new PreparedUploadSession(session.getId(), session.getFilename(), session.getContentType(),
                    session.getFileSize(), session.getObjectKey(), session.getUploadedEtag()));
        }
        return List.copyOf(prepared);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<PreparedTemporaryFile> prepareTemporaryFiles(String entityType, List<TemporaryAttachment> attachments) {
        if (attachments == null || attachments.isEmpty()) return List.of();
        EntityType type = parseEntityType(entityType);
        validateNewAttachments(attachments);
        List<PreparedTemporaryFile> prepared = new ArrayList<>();
        try {
            for (TemporaryAttachment attachment : attachments) {
                TemporarySourceInfo source = validateTemporaryObject(attachment);
                UUID id = UUID.randomUUID();
                String durable = com.lumie.file.domain.vo.FilePath.of(type, id, attachment.filename()).toObjectKey();
                PreparedTemporaryFile preparedFile = new PreparedTemporaryFile(id, attachment.filename(),
                        attachment.contentType(), attachment.fileSize(), source.objectKey(), durable,
                        source.etag(), source.lastModified());
                prepared.add(preparedFile);
            }
            return List.copyOf(prepared);
        } catch (RuntimeException exception) {
            discardPreparedFiles(prepared);
            throw exception;
        }
    }

    @Override
    @Transactional
    public List<UUID> attachPreparedFiles(String entityType, Long entityId, List<PreparedTemporaryFile> files) {
        if (files == null || files.isEmpty()) return List.of();
        EntityType type = parseEntityType(entityType);
        List<UUID> ids = new ArrayList<>();
        for (PreparedTemporaryFile prepared : files) {
            FileMetadata file = FileMetadata.create(type, entityId,
                    prepared.filename(), prepared.contentType(), prepared.fileSize(), prepared.durableObjectKey(), null);
            FileMetadata saved = fileMetadataRepository.save(file);
            operationPersistencePort.save(FileStorageOperation.promote(saved.getId(),
                    prepared.temporaryObjectKey(), prepared.durableObjectKey(), prepared.sourceEtag(),
                    prepared.fileSize(), prepared.contentType(), prepared.sourceLastModified()));
            ids.add(saved.getId());
        }
        return ids;
    }

    @Override
    @Transactional
    public List<UUID> attachUploadSessions(String entityType, Long entityId,
                                           List<PreparedUploadSession> sessions) {
        if (sessions == null || sessions.isEmpty()) return List.of();
        EntityType type = parseEntityType(entityType);
        List<UUID> ids = new ArrayList<>();
        for (PreparedUploadSession prepared : sessions) {
            uploadSessionStateService.claim(prepared.sessionId(), prepared.sessionId(), type);
            FileMetadata metadata = FileMetadata.createWithId(prepared.sessionId(), type, entityId,
                    prepared.filename(), prepared.contentType(), prepared.fileSize(), prepared.objectKey(), null);
            metadata.markReady();
            fileMetadataRepository.save(metadata);
            ids.add(metadata.getId());
        }
        return ids;
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void discardPreparedFiles(List<PreparedTemporaryFile> files) {
        if (files == null) return;
        for (PreparedTemporaryFile prepared : files) {
            try {
                storagePort.deleteObject(prepared.durableObjectKey());
            } catch (RuntimeException exception) {
                log.warn("Failed to compensate prepared object: {}", prepared.durableObjectKey(), exception);
            }
        }
    }
    @Override
    @Transactional
    public void reconcilePreparedDirectFiles(String entityType, Long entityId, List<UUID> retainedFileIds,
                                              List<PreparedTemporaryFile> preparedFiles) {
        if (retainedFileIds == null && (preparedFiles == null || preparedFiles.isEmpty())) return;
        EntityType type = parseEntityType(entityType);
        List<UUID> requested = retainedFileIds == null ? List.of() : retainedFileIds.stream().distinct().toList();
        List<FileMetadata> existing = fileMetadataRepository.findByEntityTypeAndEntityId(type, entityId);
        List<UUID> existingIds = existing.stream().map(FileMetadata::getId).toList();
        if (!existingIds.containsAll(requested)) {
            throw new BusinessException(FileErrorCode.INVALID_FILE_DATA, "Retained attachments must belong to this post");
        }
        int preparedCount = preparedFiles == null ? 0 : preparedFiles.size();
        if (requested.size() + preparedCount > MAX_ATTACHMENTS) {
            throw new BusinessException(FileErrorCode.INVALID_FILE_DATA, "A post can have at most five attachments");
        }
        deleteFilesByEntityAndIds(entityType, entityId, existingIds.stream().filter(id -> !requested.contains(id)).toList());
        attachPreparedFiles(entityType, entityId, preparedFiles);
    }

    @Override
    @Transactional
    public void reconcileUploadSessions(String entityType, Long entityId, List<UUID> retainedFileIds,
                                        List<PreparedUploadSession> sessions) {
        if (retainedFileIds == null && (sessions == null || sessions.isEmpty())) return;
        EntityType type = parseEntityType(entityType);
        List<UUID> requested = retainedFileIds == null ? List.of() : retainedFileIds.stream().distinct().toList();
        List<FileMetadata> existing = fileMetadataRepository.findByEntityTypeAndEntityId(type, entityId);
        List<UUID> existingIds = existing.stream().map(FileMetadata::getId).toList();
        if (!existingIds.containsAll(requested)) {
            throw new BusinessException(FileErrorCode.INVALID_FILE_DATA, "Retained attachments must belong to this post");
        }
        int preparedCount = sessions == null ? 0 : sessions.size();
        if (requested.size() + preparedCount > MAX_ATTACHMENTS) {
            throw new BusinessException(FileErrorCode.INVALID_FILE_DATA, "A post can have at most five attachments");
        }
        deleteFilesByEntityAndIds(entityType, entityId,
                existingIds.stream().filter(id -> !requested.contains(id)).toList());
        attachUploadSessions(entityType, entityId, sessions);
    }

    @Override
    @Transactional
    public void deleteFilesByEntity(String entityType, Long entityId) {
        EntityType type = parseEntityType(entityType);

        List<FileMetadata> files = fileMetadataRepository.findByEntityTypeAndEntityId(type, entityId);
        if (files.isEmpty()) {
            return;
        }

        for (FileMetadata file : files) {
            enqueueDelete(file);
        }
        log.info("Enqueued file deletion for entity={}/{} count={}", entityType, entityId,
                files.stream().filter(file -> file.isDeleting()).count());
    }

    @Override
    @Transactional
    public void deleteFilesByIds(List<UUID> fileIds) {
        if (fileIds == null || fileIds.isEmpty()) {
            return;
        }

        for (UUID id : fileIds) {
            fileMetadataRepository.findById(id).ifPresent(file -> {
                if (file.getEntityType() == EntityType.TEXTBOOK) {
                    throw new BusinessException(FileErrorCode.FILE_IN_USE,
                            "Archived textbook files must be preserved in their original folders");
                }
                enqueueDelete(file);
            });
        }
    }

    @Override
    @Transactional
    public void deleteFilesByEntityAndIds(String entityType, Long entityId, List<UUID> fileIds) {
        if (fileIds == null || fileIds.isEmpty()) return;
        EntityType type = parseEntityType(entityType);
        for (UUID fileId : fileIds.stream().distinct().toList()) {
            fileMetadataRepository.findById(fileId)
                    .filter(file -> file.getEntityType() == type && entityId.equals(file.getEntityId()))
                    .ifPresent(this::enqueueDelete);
        }
    }

    private void enqueueDelete(FileMetadata file) {
        if (file.isDeleting()) return;
        file.markDeleting();
        operationPersistencePort.save(FileStorageOperation.delete(
                file.getId(), file.getObjectKey(), Instant.now()));
    }

    private static EntityType parseEntityType(String entityType) {
        return Arrays.stream(EntityType.values())
                .filter(e -> e.getPathSegment().equals(entityType))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown entity type: " + entityType));
    }

    private void validateNewAttachments(List<TemporaryAttachment> attachments) {
        if (attachments.size() > MAX_ATTACHMENTS || attachments.stream().anyMatch(Objects::isNull)
                || attachments.stream().map(TemporaryAttachment::objectKey).distinct().count() != attachments.size()) {
            throw new BusinessException(FileErrorCode.INVALID_FILE_DATA, "Invalid attachment list");
        }
        for (TemporaryAttachment attachment : attachments) {
            if (attachment.fileSize() <= 0 || attachment.fileSize() > TemporaryUploadPolicy.MAX_BYTES
                    || attachment.contentType() == null || attachment.contentType().isBlank()
                    || attachment.filename() == null
                    || !TemporaryUploadPolicy.isAllowedFilename(attachment.filename())) {
                throw new BusinessException(FileErrorCode.INVALID_FILE_DATA);
            }
        }
    }

    private TemporarySourceInfo validateTemporaryObject(TemporaryAttachment attachment) {
        String tenantId = com.lumie.common.tenant.TenantContextHolder.toStorageTenantId(
                com.lumie.common.tenant.TenantContextHolder.getRequiredTenant());
        if (!FileObjectKeyFactory.isTemporaryUploadKey(tenantId, attachment.objectKey(), attachment.filename())
                || !storagePort.objectExists(attachment.objectKey())) {
            throw new BusinessException(FileErrorCode.INVALID_FILE_DATA);
        }
        long actualSize = storagePort.objectSize(attachment.objectKey());
        String actualContentType = storagePort.objectContentType(attachment.objectKey());
        String etag = storagePort.objectEtag(attachment.objectKey());
        Instant lastModified = storagePort.objectLastModified(attachment.objectKey());
        Instant now = Instant.now();
        if (actualSize != attachment.fileSize()
                || actualContentType == null || !actualContentType.equalsIgnoreCase(attachment.contentType())
                || etag == null || etag.isBlank() || lastModified == null
                || lastModified.isBefore(now.minus(TEMPORARY_SOURCE_SAFETY_WINDOW))
                || lastModified.isAfter(now.plus(Duration.ofMinutes(5)))) {
            throw new BusinessException(FileErrorCode.INVALID_FILE_DATA);
        }
        return new TemporarySourceInfo(attachment.objectKey(), etag, lastModified);
    }

    private record TemporarySourceInfo(String objectKey, String etag, Instant lastModified) { }

}
