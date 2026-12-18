package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.util.PhoneNumberUtils;
import com.lumie.exam.application.dto.response.OmrHandwritingCandidateResponse;
import com.lumie.exam.application.dto.response.OmrHandwritingSuggestionsResponse;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.exam.domain.vo.OmrHandwritingSuggestions;
import com.lumie.exam.domain.vo.OmrHandwritingSuggestions.Match;
import com.lumie.exam.domain.vo.OmrHandwritingSuggestions.Status;
import com.lumie.exam.application.port.out.OmrServicePort;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.StudentData;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class OmrHandwritingCandidateService {
    private final OmrSubmissionService.Tx submissions;
    private final OmrGradingFormService forms;
    private final OmrStoragePort storage;
    private final OmrServicePort worker;
    private final StudentService students;

    public void process(OmrHandwritingRequestedEvent event) {
        try {
            String key = submissions.loadHandwritingImageKey(event.examId(), event.submissionId());
            if (key == null) return;

            String tenant = TenantContextHolder.getRequiredTenant();
            var form = forms.forHandwriting(event.examId());
            var reading = worker.readHandwriting(storage.getObject(key), tenant, form);
            submissions.completeHandwriting(event, new OmrHandwritingSuggestions(Status.READY, match(tenant, reading)));
        } catch (BusinessException e) {
            if (e.getErrorCode() == ExamErrorCode.RESULT_NOT_FOUND) return;
            submissions.completeHandwriting(event, new OmrHandwritingSuggestions(Status.UNAVAILABLE, List.of()));
        }
    }

    public OmrHandwritingSuggestionsResponse get(Long examId, Long submissionId) {
        var suggestions = submissions.loadHandwritingSuggestions(examId, submissionId);
        if (suggestions.matches().isEmpty()) {
            return new OmrHandwritingSuggestionsResponse(suggestions.status(), List.of());
        }
        String tenant = TenantContextHolder.getRequiredTenant();
        var ids = suggestions.matches().stream().map(Match::studentId).toList();
        Map<Long, StudentData> active = new LinkedHashMap<>();
        students.getStudentsByIds(tenant, ids).students().stream()
                .filter(StudentData::isActive)
                .filter(student -> PhoneNumberUtils.isValidStudentPhone(student.studentPhone()))
                .forEach(student -> active.put(student.id(), student));
        var candidates = suggestions.matches().stream()
                .filter(match -> active.containsKey(match.studentId()))
                .map(match -> {
                    var student = active.get(match.studentId());
                    return new OmrHandwritingCandidateResponse(student.id(), student.studentName(),
                            student.studentPhone(), match.nameMatched(), match.phoneMatched());
                }).toList();
        return new OmrHandwritingSuggestionsResponse(suggestions.status(), candidates);
    }

    private List<Match> match(String tenant, OmrServicePort.HandwritingReading reading) {
        String phone = reading.phone() != null && reading.phone().matches("[0-9]{8}")
                ? "010" + reading.phone() : null;
        String name = normalizedName(reading.name());
        Map<Long, StudentData> candidates = new LinkedHashMap<>();
        if (phone != null) {
            students.getStudentByPhone(tenant, phone).filter(StudentData::isActive)
                    .ifPresent(student -> candidates.put(student.id(), student));
        }
        if (name.matches("[가-힣]{2,10}")) {
            List<Long> userIds = students.searchUserIds(tenant, name);
            if (!userIds.isEmpty()) {
                students.getStudentsByUserIds(tenant, userIds).students().stream()
                        .filter(StudentData::isActive)
                        .filter(student -> name.equals(normalizedName(student.studentName())))
                        .forEach(student -> candidates.put(student.id(), student));
            }
        }
        return candidates.values().stream()
                .filter(student -> PhoneNumberUtils.isValidStudentPhone(PhoneNumberUtils.toDigits(student.studentPhone())))
                .map(student -> new Match(student.id(), !name.isEmpty() && name.equals(normalizedName(student.studentName())),
                        phone != null && phone.equals(PhoneNumberUtils.toDigits(student.studentPhone()))))
                .sorted(Comparator.comparing(Match::phoneMatched).reversed()
                        .thenComparing(Comparator.comparing(Match::nameMatched).reversed())
                        .thenComparing(Match::studentId))
                .limit(8)
                .toList();
    }

    private static String normalizedName(String name) {
        return name == null ? "" : java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFC)
                .replaceAll("\\s+", "");
    }
}
