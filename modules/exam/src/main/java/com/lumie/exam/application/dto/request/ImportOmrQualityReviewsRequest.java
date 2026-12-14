package com.lumie.exam.application.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record ImportOmrQualityReviewsRequest(
        @NotEmpty @Size(max = 6000) List<@NotNull @Valid OmrQualityReviewImportItemRequest> items
) {
}
