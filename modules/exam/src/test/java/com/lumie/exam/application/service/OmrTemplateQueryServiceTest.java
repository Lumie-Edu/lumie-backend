package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.exam.application.port.out.OmrTemplateAnalysisJobPersistencePort;
import com.lumie.exam.application.port.out.OmrTemplateRegistrationPersistencePort;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.OmrTemplateRegistration;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;
import com.lumie.file.api.FileService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class OmrTemplateQueryServiceTest {
    @Test
    void currentSourceUsesTheSharedFileDownloadEndpoint() {
        var registration = OmrTemplateRegistration.create(mock(Exam.class));
        ReflectionTestUtils.setField(registration, "version", 3L);
        registration.beginAnalysis("tenant/private-object", "a".repeat(64));
        var repository = mock(OmrTemplateRegistrationPersistencePort.class);
        var storage = mock(OmrStoragePort.class);
        var files = mock(FileService.class);
        var fileId = UUID.randomUUID();
        when(repository.findByExamId(42L)).thenReturn(Optional.of(registration));
        when(files.findOmrTemplateFileId(42L, "tenant/private-object")).thenReturn(Optional.of(fileId));
        var service = new OmrTemplateQueryService(new OmrTemplateQueryService.Reader(repository, files), storage, files);

        var result = service.get(42L);
        assertThat(result.draftImageUrl()).isEqualTo("/v1/files/" + fileId + "/download");
        assertThat(result.status()).isEqualTo("ANALYZING");
        assertThat(result.version()).isEqualTo(3L);
    }

    @Test
    void existingSourceIsRegisteredInTheSharedFileService() {
        var registration = OmrTemplateRegistration.create(mock(Exam.class));
        registration.beginAnalysis("tenant/private-object.png", "a".repeat(64));
        var repository = mock(OmrTemplateRegistrationPersistencePort.class);
        when(repository.findByExamId(42L)).thenReturn(Optional.of(registration));
        when(repository.findByExamIdForUpdate(42L)).thenReturn(Optional.of(registration));
        var storage = mock(OmrStoragePort.class);
        var files = mock(FileService.class);
        var fileId = UUID.randomUUID();
        when(files.findOmrTemplateFileId(42L, "tenant/private-object.png")).thenReturn(Optional.empty());
        when(files.registerOmrTemplateFile(42L, "tenant/private-object.png", "image/png", 2)).thenReturn(fileId);
        when(storage.getObject("tenant/private-object.png")).thenReturn(new byte[]{1, 2});
        var service = new OmrTemplateQueryService(new OmrTemplateQueryService.Reader(repository, files), storage, files);
        assertThat(service.get(42L).draftImageUrl()).isEqualTo("/v1/files/" + fileId + "/download");
        assertThatThrownBy(() -> new OmrTemplateQueryService.Reader(repository, files)
                .ensureImageMetadata(42L, "tenant/other.png", "image/png", 2)).isInstanceOf(BusinessException.class);
    }

    @Test
    void inaccessibleExamReturnsNoTemplate() {
        var repository = mock(OmrTemplateRegistrationPersistencePort.class);
        when(repository.findByExamId(99L)).thenReturn(Optional.empty());
        var files = mock(FileService.class);
        var service = new OmrTemplateQueryService(new OmrTemplateQueryService.Reader(repository, files), mock(OmrStoragePort.class), files);
        assertThatThrownBy(() -> service.get(99L)).isInstanceOf(BusinessException.class);
    }

}
