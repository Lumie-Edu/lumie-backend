package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticQuery.ClassEnrollmentPreview;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassEnrollmentEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassEnrollmentOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.EnrollmentTarget;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassEnrollmentApprovalService;
import com.lumie.student.api.StudentService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ClassEnrollmentTargets {
    private static final int MAX_ACCOUNTS = 1000;

    private final AuthService accounts;
    private final StudentService students;
    private final ClassEnrollmentApprovalService classes;

    public ClassEnrollmentEvidence resolve(ClassEnrollmentPreview query) {
        var accountIds = accounts.findAccountIdsByDisplayName(query.studentName(), MAX_ACCOUNTS + 1);
        if (accountIds.size() > MAX_ACCOUNTS) return unavailable(ClassEnrollmentOutcome.AMBIGUOUS);
        if (accountIds.isEmpty()) return unavailable(ClassEnrollmentOutcome.STUDENT_NOT_FOUND);

        var candidates = students.findActiveAssistantIdentitiesByAccountIds(accountIds, null, 2);
        if (candidates.isEmpty()) return unavailable(ClassEnrollmentOutcome.STUDENT_NOT_FOUND);
        if (candidates.size() != 1) return unavailable(ClassEnrollmentOutcome.AMBIGUOUS);
        var student = candidates.getFirst();

        var matches = classes.findExactClassTargets(query.className());
        if (matches.isEmpty()) return unavailable(ClassEnrollmentOutcome.CLASS_NOT_FOUND);
        if (matches.size() != 1) return unavailable(ClassEnrollmentOutcome.AMBIGUOUS);
        var classroom = matches.getFirst();
        if (classes.hasEnrollment(classroom.classId(), student.studentId())) {
            return unavailable(ClassEnrollmentOutcome.ALREADY_REGISTERED);
        }
        return new ClassEnrollmentEvidence(ClassEnrollmentOutcome.READY, query.studentName(), classroom.name(),
                new EnrollmentTarget(student.userId(), student.studentId(), classroom));
    }

    private static ClassEnrollmentEvidence unavailable(ClassEnrollmentOutcome outcome) {
        return new ClassEnrollmentEvidence(outcome, null, null, null);
    }
}
