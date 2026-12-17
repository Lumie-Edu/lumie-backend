package com.lumie.exam.application.service;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.port.out.OmrStoragePort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OmrTemplateUploadServiceTest {
    @AfterEach void clearTenant() { TenantContextHolder.clear(); }

    private byte[] blankPng() throws Exception {
        return blankImage("png");
    }

    private byte[] blankImage(String format) throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(30, 20, BufferedImage.TYPE_INT_RGB), format, output);
        return output.toByteArray();
    }

    @Test
    void storesBlankImageAndStartsALibraryScopedJob() throws Exception {
        TenantContextHolder.setTenant("academy-a");
        var storage = mock(OmrStoragePort.class);
        var tx = mock(OmrTemplateService.Tx.class);
        when(tx.beginLibraryForm(eq(42L), anyString(), anyString(), eq("academy-a"), eq("request-1")))
                .thenReturn(new OmrTemplateService.BeginResult(11L, true));
        var service = new OmrTemplateService(storage, tx);
        var result = service.uploadLibraryForm(42L, blankPng(), "request-1");
        assertThat(result.jobId()).isEqualTo(11L);
        verify(tx).requireLibraryForm(42L);
        var stored = org.mockito.ArgumentCaptor.forClass(byte[].class);
        verify(storage).putObject(anyString(), stored.capture(), eq("image/png"));
        assertThat(stored.getValue()).isEqualTo(blankPng());
        String digest = java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(stored.getValue()));
        verify(tx).beginLibraryForm(eq(42L), anyString(), eq(digest), eq("academy-a"), eq("request-1"));
    }

    @Test
    void deletesUploadedObjectWhenDatabaseStartFails() throws Exception {
        TenantContextHolder.setTenant("academy-a");
        var storage = mock(OmrStoragePort.class);
        var tx = mock(OmrTemplateService.Tx.class);
        when(tx.beginLibraryForm(anyLong(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("database unavailable"));
        var service = new OmrTemplateService(storage, tx);
        assertThatThrownBy(() -> service.uploadLibraryForm(42L, blankPng(), "request-1"))
                .isInstanceOf(IllegalStateException.class);
        verify(storage).deleteObjects(anyList());
    }

    @Test
    void rejectsInvalidImageBeforeObjectUpload() {
        TenantContextHolder.setTenant("academy-a");
        var storage = mock(OmrStoragePort.class);
        var service = new OmrTemplateService(storage, mock(OmrTemplateService.Tx.class));
        assertThatThrownBy(() -> service.uploadLibraryForm(42L, new byte[]{1, 2, 3}, "request-1"))
                .isInstanceOf(RuntimeException.class);
        verify(storage, never()).putObject(anyString(), any(byte[].class), anyString());
    }

    @Test
    void libraryUploadUsesLibraryNamespaceAndReleasesDuplicateSource() throws Exception {
        TenantContextHolder.setTenant("academy-a");
        var storage = mock(OmrStoragePort.class);
        var tx = mock(OmrTemplateService.Tx.class);
        when(tx.beginLibraryForm(eq(7L), anyString(), anyString(), eq("academy-a"), eq("retry")))
                .thenReturn(new OmrTemplateService.BeginResult(18L, false));
        var service = new OmrTemplateService(storage, tx);

        var result = service.uploadLibraryForm(7L, blankImage("jpg"), "retry");

        assertThat(result.jobId()).isEqualTo(18L);
        assertThat(result.created()).isFalse();
        verify(tx).requireLibraryForm(7L);
        var key = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(storage).putObject(key.capture(), any(byte[].class), eq("image/jpeg"));
        assertThat(key.getValue()).contains("/omr/library/7/").endsWith("/image.jpg");
        verify(storage).deleteObjects(java.util.List.of(key.getValue()));
    }

    @Test
    void rejectsEmptyUnsupportedAndOversizeSourcesBeforeStorage() throws Exception {
        TenantContextHolder.setTenant("academy-a");
        var storage = mock(OmrStoragePort.class);
        var tx = mock(OmrTemplateService.Tx.class);
        var service = new OmrTemplateService(storage, tx);
        for (byte[] source : java.util.List.of(new byte[0], blankImage("gif"), new byte[5 * 1024 * 1024 + 1])) {
            assertThatThrownBy(() -> service.uploadLibraryForm(42L, source, "upload"))
                    .isInstanceOf(com.lumie.common.exception.BusinessException.class);
        }
        verifyNoInteractions(storage, tx);
    }


    @Test
    void replayedLibraryRequestChecksDigestAndDoesNotQueueAnotherAnalysis() {
        var registrations = mock(com.lumie.exam.application.port.out.OmrTemplateRegistrationPersistencePort.class);
        var jobs = mock(com.lumie.exam.application.port.out.OmrTemplateAnalysisJobPersistencePort.class);
        var events = mock(org.springframework.context.ApplicationEventPublisher.class);
        var form = com.lumie.exam.domain.entity.OmrTemplateRegistration.createLibraryForm("양식");
        org.springframework.test.util.ReflectionTestUtils.setField(form, "id", 7L);
        var job = mock(com.lumie.exam.domain.entity.OmrTemplateAnalysisJob.class);
        when(job.getId()).thenReturn(18L);
        when(job.getSourceDigest()).thenReturn("a".repeat(64));
        when(registrations.lockLibraryForm(7L)).thenReturn(java.util.Optional.of(form));
        when(jobs.findByRegistrationIdAndIdempotencyKey(7L, "retry")).thenReturn(java.util.Optional.of(job));
        var tx = new OmrTemplateService.Tx(registrations, jobs, events);

        assertThat(tx.beginLibraryForm(7L, "duplicate", "a".repeat(64), "academy", "retry"))
                .isEqualTo(new OmrTemplateService.BeginResult(18L, false));
        assertThatThrownBy(() -> tx.beginLibraryForm(7L, "different", "b".repeat(64), "academy", "retry"))
                .isInstanceOf(com.lumie.common.idempotency.IdempotencyConflictException.class);
        assertThatThrownBy(() -> tx.beginLibraryForm(8L, "missing", "a".repeat(64), "academy", "retry"))
                .isInstanceOf(com.lumie.common.exception.BusinessException.class);
        assertThatThrownBy(() -> tx.requireLibraryForm(8L))
                .isInstanceOf(com.lumie.common.exception.BusinessException.class);
        assertThatThrownBy(() -> tx.requireLibraryForm(9L))
                .isInstanceOf(com.lumie.common.exception.BusinessException.class);
        verifyNoInteractions(events);
    }

    @Test
    void rejectsInvalidRegistrationIdentityAndRequestKeyBeforeStorage() throws Exception {
        var storage = mock(OmrStoragePort.class);
        var tx = mock(OmrTemplateService.Tx.class);
        var service = new OmrTemplateService(storage, tx);
        var image = blankPng();
        assertThatThrownBy(() -> service.uploadLibraryForm(null, image, "key")).isInstanceOf(com.lumie.common.exception.BusinessException.class);
        assertThatThrownBy(() -> service.uploadLibraryForm(0L, image, "key")).isInstanceOf(com.lumie.common.exception.BusinessException.class);
        for (String key : java.util.Arrays.asList(null, " ", "k".repeat(101))) {
            assertThatThrownBy(() -> service.uploadLibraryForm(42L, image, key))
                    .isInstanceOf(com.lumie.common.exception.BusinessException.class);
        }
        verifyNoInteractions(storage, tx);
    }

}
