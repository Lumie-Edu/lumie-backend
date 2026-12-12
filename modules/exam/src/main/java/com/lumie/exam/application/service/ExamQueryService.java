package com.lumie.exam.application.service;

import com.lumie.exam.application.dto.response.ExamFullResponse;
import com.lumie.exam.application.dto.response.ExamListItemResponse;
import com.lumie.exam.application.dto.response.ExamResponse;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.common.exception.BusinessException;
import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import com.lumie.exam.domain.vo.ExamSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(readOnly = true)
public class ExamQueryService {

    private final ExamPersistencePort examRepository;
    private final ExamResultPersistencePort resultRepository;

    public ExamResponse getExam(Long examId) {
        log.debug("Getting exam: {}", examId);

        Exam exam = examRepository.findById(examId)
                .orElseThrow(() -> new BusinessException(ExamErrorCode.EXAM_NOT_FOUND));

        return ExamResponse.from(exam);
    }

    public ExamFullResponse getExamFull(Long examId) {
        log.debug("Getting exam full (admin): {}", examId);

        Exam exam = examRepository.findById(examId)
                .orElseThrow(() -> new BusinessException(ExamErrorCode.EXAM_NOT_FOUND));

        return ExamFullResponse.from(exam);
    }

    public PageResult<ExamListItemResponse> listExams(PageQuery pageable, String search) {
        log.debug("Listing all exams with pagination");

        String normalizedSearch = search == null ? "" : search.trim();
        PageResult<Exam> exams = normalizedSearch.isEmpty()
                ? examRepository.findBySource(ExamSource.EXAM_MANAGEMENT, pageable)
                : examRepository.findBySourceAndNameContainingIgnoreCase(
                        ExamSource.EXAM_MANAGEMENT, normalizedSearch, pageable);
        List<Long> examIds = exams.items().stream().map(Exam::getId).toList();
        Map<Long, ExamResultPersistencePort.ExamListAggregateRow> aggregates = examIds.isEmpty()
                ? Map.of()
                : resultRepository.aggregateExamList(examIds).stream()
                        .collect(Collectors.toMap(
                                ExamResultPersistencePort.ExamListAggregateRow::getExamId,
                                Function.identity()));

        return exams.map(exam -> {
            var aggregate = aggregates.get(exam.getId());
            return ExamListItemResponse.from(
                    exam,
                    aggregate == null ? 0 : aggregate.getParticipantCount(),
                    aggregate == null ? null : aggregate.getAverageScore());
        });
    }
}
