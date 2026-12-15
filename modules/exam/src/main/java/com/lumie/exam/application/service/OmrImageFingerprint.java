package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.exception.ExamErrorCode;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Content identity for OMR images, independent of their MinIO object key. */
public final class OmrImageFingerprint {

    private OmrImageFingerprint() {}

    public static String sha256(byte[] imageBytes) {
        if (imageBytes == null || imageBytes.length == 0) {
            throw new BusinessException(ExamErrorCode.OMR_GRADING_FAILED, "Cannot fingerprint an empty OMR image.");
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(imageBytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new BusinessException(ExamErrorCode.OMR_GRADING_FAILED, "SHA-256 is unavailable.", exception);
        }
    }
}
