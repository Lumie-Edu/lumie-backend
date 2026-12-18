package com.lumie.exam.application.dto.response;

public record OmrHandwritingCandidateResponse(Long studentId, String studentName, String phoneNumber,
                                               boolean nameMatched, boolean phoneMatched) {}
