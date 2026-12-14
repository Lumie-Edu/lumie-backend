package com.lumie.exam.adapter.in.web;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.port.out.OmrTemplateAnalysisJobPersistencePort;
import com.lumie.exam.domain.entity.OmrTemplateAnalysisJob;
import com.lumie.file.api.FileObjectService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class InternalOmrTemplateFileControllerTest {
    @AfterEach void clear() { TenantContextHolder.clear(); }

    @Test
    void activeJobReceivesAJobScopedDownloadGrant() {
        TenantContextHolder.setTenant("academy-a");
        var jobs = mock(OmrTemplateAnalysisJobPersistencePort.class);
        var files = mock(FileObjectService.class);
        var job = mock(OmrTemplateAnalysisJob.class);
        when(jobs.findById(12L)).thenReturn(Optional.of(job));
        when(job.getTenantSlug()).thenReturn("academy-a");
        when(job.getStatus()).thenReturn("PENDING");
        when(job.getSourceKey()).thenReturn("academy/private");
        when(files.presignedInternalDownloadUrl("academy/private", 900)).thenReturn("https://storage.invalid/signed");
        var controller = new InternalOmrTemplateFileController(new InternalOmrTemplateFileController.Reader(jobs), files);
        assertThat(controller.download(12L).getBody().downloadUrl()).isEqualTo("https://storage.invalid/signed");
    }

    @Test
    void foreignTenantCannotObtainTheSourceGrant() {
        TenantContextHolder.setTenant("academy-b");
        var jobs = mock(OmrTemplateAnalysisJobPersistencePort.class);
        var files = mock(FileObjectService.class);
        var job = mock(OmrTemplateAnalysisJob.class);
        when(jobs.findById(12L)).thenReturn(Optional.of(job));
        when(job.getTenantSlug()).thenReturn("academy-a");
        when(job.getStatus()).thenReturn("PENDING");
        var controller = new InternalOmrTemplateFileController(new InternalOmrTemplateFileController.Reader(jobs), files);
        assertThatThrownBy(() -> controller.download(12L)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(files);
    }
}
