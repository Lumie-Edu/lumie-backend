package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import com.lumie.exam.application.dto.response.OmrQualityReviewItemResponse;
import com.lumie.exam.application.port.out.OmrSubmissionPersistencePort;
import com.lumie.exam.domain.entity.OmrSubmission;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.domain.vo.OmrQualityReviewStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class OmrQualityReviewService {

    private final OmrSubmissionPersistencePort submissionRepository;

    @Transactional(readOnly = true)
    public PageResult<OmrQualityReviewItemResponse> list(
            OmrQualityReviewStatus status, boolean todo, boolean includeAll, PageQuery pageable) {
        return submissionRepository.findGoldenReviewQueue(status, todo, includeAll, pageable)
                .map(OmrQualityReviewItemResponse::from);
    }

    @Transactional
    public OmrQualityReviewItemResponse update(Long submissionId, OmrQualityReviewStatus status) {
        OmrSubmission submission = submissionRepository.findById(submissionId)
                .orElseThrow(() -> new BusinessException(ExamErrorCode.OMR_IMAGE_NOT_FOUND,
                        "OMR 제출물을 찾을 수 없습니다."));
        submission.setQualityReviewStatus(status, Instant.now());
        return OmrQualityReviewItemResponse.from(submission);
    }

}
