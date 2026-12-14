package com.lumie.file.adapter.in.internal;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.file.application.port.out.FileMetadataPersistencePort;
import com.lumie.file.application.port.out.FileStorageOperationPersistencePort;
import com.lumie.file.application.port.out.StoragePort;
import com.lumie.file.domain.entity.FileMetadata;
import com.lumie.file.domain.vo.EntityType;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OmrTemplateFileRegistrationTest {
    @Test
    void registersReadyMetadataAndReusesAnExistingSource() {
        var metadata = mock(FileMetadataPersistencePort.class);
        var adapter = new FileServiceAdapter(metadata, mock(StoragePort.class), mock(FileStorageOperationPersistencePort.class));
        when(metadata.findByEntityTypeAndEntityId(EntityType.OMR, 42L)).thenReturn(List.of());
        when(metadata.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        TenantContextHolder.withinContext("tenant-one", 1L, (Runnable) () -> {
            var id = adapter.registerOmrTemplateFile(42L, "tenant-one/omr/templates/42/uuid/image.png", "image/png", 128);
            assertThat(id).isNotNull();
            var captor = org.mockito.ArgumentCaptor.forClass(FileMetadata.class);
            verify(metadata).save(captor.capture());
            assertThat(captor.getValue().isReady()).isTrue();
            when(metadata.findByEntityTypeAndEntityId(EntityType.OMR, 42L)).thenReturn(List.of(captor.getValue()));
            assertThat(adapter.registerOmrTemplateFile(42L, "tenant-one/omr/templates/42/uuid/image.png", "image/png", 128)).isEqualTo(id);
            assertThatThrownBy(() -> adapter.registerOmrTemplateFile(42L, "other/omr/templates/42/image.png", "image/png", 128))
                    .isInstanceOf(BusinessException.class);
        });
        verify(metadata, times(1)).save(any());
    }
    @Test
    void rejectsInvalidIdentityNamespaceContentTypeAndSize() {
        var metadata = mock(FileMetadataPersistencePort.class);
        var adapter = new FileServiceAdapter(metadata, mock(StoragePort.class), mock(FileStorageOperationPersistencePort.class));
        TenantContextHolder.withinContext("tenant-one", 1L, (Runnable) () -> {
            String key = "tenant-one/omr/templates/42/image.jpg";
            for (Long id : java.util.Arrays.asList(null, 0L)) {
                assertThatThrownBy(() -> adapter.registerOmrTemplateFile(id, key, "image/jpeg", 1))
                        .isInstanceOf(BusinessException.class);
            }
            for (String source : java.util.Arrays.asList(null, "other/omr/templates/42/image.jpg")) {
                assertThatThrownBy(() -> adapter.registerOmrTemplateFile(42L, source, "image/jpeg", 1))
                        .isInstanceOf(BusinessException.class);
            }
            assertThatThrownBy(() -> adapter.registerOmrTemplateFile(42L, key, "image/gif", 1)).isInstanceOf(BusinessException.class);
            for (long size : new long[]{0, 5 * 1024 * 1024 + 1}) {
                assertThatThrownBy(() -> adapter.registerOmrTemplateFile(42L, key, "image/jpeg", size)).isInstanceOf(BusinessException.class);
            }
        });
        verifyNoInteractions(metadata);
    }

    @Test
    void lookupSkipsUnreadyAndDifferentSourcesAndRegistersJpeg() {
        var metadata = mock(FileMetadataPersistencePort.class);
        var adapter = new FileServiceAdapter(metadata, mock(StoragePort.class), mock(FileStorageOperationPersistencePort.class));
        String key = "tenant-one/omr/templates/42/image.jpg";
        var pending = FileMetadata.create(EntityType.OMR, 42L, "image.jpg", "image/jpeg", 10L, key, null);
        var different = FileMetadata.create(EntityType.OMR, 42L, "image.jpg", "image/jpeg", 10L, key + "-other", null);
        different.markReady();
        when(metadata.findByEntityTypeAndEntityId(EntityType.OMR, 42L)).thenReturn(List.of(pending, different));
        when(metadata.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        TenantContextHolder.withinContext("tenant-one", 1L, (Runnable) () -> {
            assertThat(adapter.findOmrTemplateFileId(42L, key)).isEmpty();
            assertThat(adapter.registerOmrTemplateFile(42L, key, "image/jpeg", 10)).isNotNull();
        });
        var captor = org.mockito.ArgumentCaptor.forClass(FileMetadata.class);
        verify(metadata).save(captor.capture());
        assertThat(captor.getValue().getOriginalFilename()).isEqualTo("image.jpg");
    }
}
