package com.lumie.exam.application.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record ImportOmrQualityReviewsRequest(
        @NotNull @Size(min = 1, max = 6000) List<@NotNull @Valid OmrQualityReviewImportItemRequest> items
) {
}
