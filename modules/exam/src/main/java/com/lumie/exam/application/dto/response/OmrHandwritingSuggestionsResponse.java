package com.lumie.exam.application.dto.response;

import com.lumie.exam.domain.vo.OmrHandwritingSuggestions.Status;
import java.util.List;

public record OmrHandwritingSuggestionsResponse(Status status, List<OmrHandwritingCandidateResponse> candidates) {}
