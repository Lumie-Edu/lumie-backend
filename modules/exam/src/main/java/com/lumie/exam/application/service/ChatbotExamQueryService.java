package com.lumie.exam.application.service;

import com.lumie.exam.api.ExamService.*;
import com.lumie.exam.application.port.out.ExamPersistencePort;
import com.lumie.exam.application.port.out.ExamResultPersistencePort;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.lumie.exam.domain.entity.ExamResult;
import com.lumie.exam.domain.vo.ExamSource;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.exception.CommonErrorCode;
import com.lumie.common.paging.PageQuery;
import java.time.Instant;
import java.util.Objects;

@Service
@RequiredArgsConstructor
@Transactional(readOnly=true)
public class ChatbotExamQueryService {
    private final ExamPersistencePort exams;
    private final ExamResultPersistencePort results;
    private final StatisticsCalculator calculator;
    private final GradeCalculator grades;
    public ChatbotScoreHistory studentHistory(Long studentId,Long examId,int page,int size) {
        if (studentId==null || page<0 || page>3 || size<1 || size>50) throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        var selected=results.findChatbotHistory(studentId,examId,PageQuery.of(page, size, List.of(new PageQuery.Order("createdAt", PageQuery.Direction.DESC),
                new PageQuery.Order("id", PageQuery.Direction.DESC))));
        var relative=selected.items().stream().map(ExamResult::getExam)
                .filter(exam -> exam.getGradingType()==com.lumie.exam.domain.vo.GradingType.RELATIVE).map(exam -> exam.getId()).distinct().toList();
        var cohorts=relative.isEmpty()?java.util.Map.<Long,List<Integer>>of():results.findByExamIdIn(relative).stream()
                .collect(java.util.stream.Collectors.groupingBy(row -> row.getExam().getId(),java.util.stream.Collectors.mapping(ExamResult::getTotalScore,java.util.stream.Collectors.toList())));
        var rows=selected.items().stream().map(row -> {
            var exam=row.getExam();
            var official=grades.resolveStoredOrRelativeGrade(exam,row,cohorts.getOrDefault(exam.getId(),List.of()));
            return new ChatbotHistoryScore(row.getStudentId(),exam.getId(),exam.getName(),row.getTotalScore(),official,row.passStatus(),
                    exam.getCategory().name(),row.getUpdatedAt()==null?null:row.getUpdatedAt().toString());
        }).toList();
        return new ChatbotScoreHistory(rows,selected.total(),page,size,selected.hasNext());
    }
    public ChatbotExamMatches findExact(String name,List<Long> permissionStudentIds) {
        if (name==null || name.isBlank() || name.length()>200) throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        if (permissionStudentIds!=null && permissionStudentIds.isEmpty()) return new ChatbotExamMatches(List.of(),0);
        var page=exams.findExactName(name.strip(),permissionStudentIds,PageQuery.of(0, 21, List.of(new PageQuery.Order("id", PageQuery.Direction.ASC))));
        return new ChatbotExamMatches(page.items().stream().map(this::descriptor).toList(),page.total());
    }
    public Optional<ChatbotExamDescriptor> get(Long id,List<Long> permissionStudentIds) {
        if (permissionStudentIds!=null && permissionStudentIds.isEmpty()) return Optional.empty();
        return exams.findChatbotExamById(id,ExamSource.EXAM_MANAGEMENT)
                .filter(exam -> permissionStudentIds == null || results.existsVisibleChatbotResult(id, permissionStudentIds))
                .map(this::descriptor);
    }
    public ChatbotExamMatches findExactAssignmentExam(String name) {
        if (name==null || name.isBlank() || name.length()>200) throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        var page=exams.findExactNameBySource(name.strip(),ExamSource.ASSIGNMENT,PageQuery.of(0, 21, List.of(new PageQuery.Order("id", PageQuery.Direction.ASC))));
        return new ChatbotExamMatches(page.items().stream().map(this::descriptor).toList(),page.total());
    }

    public Optional<ChatbotExamDescriptor> getAssignmentExam(Long id) {
        return exams.findChatbotExamById(id,ExamSource.ASSIGNMENT).map(this::descriptor);
    }

    public ChatbotExamAggregate summarize(Long id,List<Long> cohortStudentIds,Integer scoreBelow) {
        if (scoreBelow!=null && (scoreBelow<0 || scoreBelow>10000)) throw new BusinessException(CommonErrorCode.INVALID_INPUT);
        if (!exams.existsById(id)) {
            throw new BusinessException(ExamErrorCode.EXAM_NOT_FOUND);
        }
        var selected = results.findChatbotScores(id, cohortStudentIds, scoreBelow);
        var scores = selected.stream().map(ExamResultPersistencePort.ChatbotScoreRow::getTotalScore).toList();
        Double mean=scores.isEmpty()?null:Math.round(calculator.calculateMean(scores)*10)/10.0;
        var bands=calculator.calculateScoreRanges(scores).stream().map(row -> new ChatbotScoreBand(row.range(),row.count(),row.percentage())).toList();
        var subjects = selected.stream().map(ExamResultPersistencePort.ChatbotScoreRow::getVisibleStudentId)
                .filter(Objects::nonNull).distinct().sorted().toList();
        return new ChatbotExamAggregate(id, selected.size(), mean, bands, subjects, Instant.now().toString());
    }

    private ChatbotExamDescriptor descriptor(ExamPersistencePort.ChatbotExamRow exam) {
        return new ChatbotExamDescriptor(exam.getId(), exam.getName(), exam.getCategory().name(),
                exam.getCreatedAt() == null ? null : exam.getCreatedAt().toString());
    }
}
