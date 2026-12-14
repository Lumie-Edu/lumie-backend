package com.lumie.exam.application.dto.request;

import com.lumie.exam.domain.vo.OmrQualityReviewStatus;
import jakarta.validation.constraints.NotNull;

public record UpdateOmrQualityReviewRequest(@NotNull OmrQualityReviewStatus status) {
}
