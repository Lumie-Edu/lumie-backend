package com.lumie.exam.application.service;

import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.exam.application.port.out.OmrSubmissionPersistencePort;
import com.lumie.exam.domain.entity.OmrSubmission;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class OmrImageFingerprintBackfillServiceTest {

    private final OmrSubmissionPersistencePort submissions = mock(OmrSubmissionPersistencePort.class);
    private final OmrSubmissionService submissionService = mock(OmrSubmissionService.class);
    private final OmrStoragePort storage = mock(OmrStoragePort.class);
    private final OmrImageFingerprintBackfillService service =
            new OmrImageFingerprintBackfillService(submissions, submissionService, storage);

    @Test
    void backfillsSha256FromThePermanentMinioObjectInBoundedBatches() {
        var submission = mock(OmrSubmission.class);
        when(submission.getId()).thenReturn(55L);
        when(submission.getOmrImageKey()).thenReturn("tenant/omr/submissions/55.png");
        when(submissions.findSucceededWithoutImageSha256After(0L, 250)).thenReturn(List.of(submission));
        when(storage.getObject("tenant/omr/submissions/55.png")).thenReturn(new byte[] {1});
        when(submissionService.setImageSha256IfMissing(55L,
                "4bf5122f344554c53bde2ebb8cd2b7e3d1600ad631c385a5d7cce23c7785459a"))
                .thenReturn(true);
        when(submissions.countSucceededWithoutImageSha256()).thenReturn(0L);

        var result = service.backfillBatch(0L, 250);

        assertThat(result).isEqualTo(new OmrImageFingerprintBackfillService.BatchResult(1, 1, 0, 0, 55L));
        verify(storage).getObject("tenant/omr/submissions/55.png");
        verify(submissionService).setImageSha256IfMissing(55L,
                "4bf5122f344554c53bde2ebb8cd2b7e3d1600ad631c385a5d7cce23c7785459a");
    }
}
