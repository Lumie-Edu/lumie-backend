package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import com.lumie.exam.application.dto.request.ImportOmrQualityReviewsRequest;
import com.lumie.exam.application.dto.request.OmrQualityReviewImportItemRequest;
import com.lumie.exam.application.dto.response.OmrQualityReviewItemResponse;
import com.lumie.exam.application.port.out.OmrSubmissionPersistencePort;
import com.lumie.exam.domain.entity.OmrSubmission;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.domain.vo.OmrQualityReviewStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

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

    @Transactional
    public int importReviews(ImportOmrQualityReviewsRequest request) {
        List<OmrQualityReviewImportItemRequest> items = request.items();
        List<Long> ids = items.stream().map(OmrQualityReviewImportItemRequest::submissionId).toList();
        if (new HashSet<>(ids).size() != ids.size()) {
            throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA,
                    "가져오기 파일에 중복된 OMR 제출 ID가 있습니다.");
        }
        List<OmrSubmission> submissions = submissionRepository.findByIds(ids);
        if (submissions.size() != ids.size()) {
            throw new BusinessException(ExamErrorCode.OMR_IMAGE_NOT_FOUND,
                    "현재 학원에 속하지 않거나 이미지를 사용할 수 없는 OMR 제출물이 포함되어 있습니다.");
        }
        Map<Long, OmrQualityReviewImportItemRequest> byId = items.stream().collect(
                Collectors.toMap(OmrQualityReviewImportItemRequest::submissionId, Function.identity()));
        Instant now = Instant.now();
        for (OmrSubmission submission : submissions) {
            submission.setQualityReviewStatus(byId.get(submission.getId()).status(), now);
        }
        submissionRepository.saveAll(submissions);
        return submissions.size();
    }
}
