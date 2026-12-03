package com.lumie.exam.application.service;

import java.util.Map;

/** Keeps download and ZIP entry names stable and safe for filenames. */
final class ReportArchiveNames {

    private ReportArchiveNames() {
    }

    static String buildReportFilename(String studentName, String examName) {
        return buildReportFilename(studentName, examName, ReportFileFormat.PDF_EXTENSION);
    }

    static String buildReportFilename(String studentName, String examName, String extension) {
        return sanitizeFilenamePart(studentName) + "_" + sanitizeFilenamePart(examName) + extension;
    }

    static String buildZipFilename(String examName) {
        return sanitizeFilenamePart(examName) + "_리포트.zip";
    }

    static String uniqueFilename(String filename, Map<String, Integer> counts) {
        int count = counts.getOrDefault(filename, 0) + 1;
        counts.put(filename, count);
        if (count == 1) {
            return filename;
        }

        int dotIndex = filename.lastIndexOf('.');
        if (dotIndex <= 0) {
            return filename + "_" + count;
        }
        return filename.substring(0, dotIndex) + "_" + count + filename.substring(dotIndex);
    }

    private static String sanitizeFilenamePart(String value) {
        String sanitized = value == null ? "" : value.trim();
        sanitized = sanitized
                .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", "_")
                .replaceAll("\\s+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_+|_+$", "");
        return sanitized.isBlank() ? "리포트" : sanitized;
    }

}
