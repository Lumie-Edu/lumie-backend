package com.lumie.exam.api;

import java.util.List;

/** Exam's internal report job contract. The caller owns authorization and approval. */
public interface ExamReportRequestService {
    List<Long> reportStudentIds(long examId, int limit);
    long queueReport(long examId, List<Long> studentIds);
}
