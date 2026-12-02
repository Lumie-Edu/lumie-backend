package com.lumie.ai.adapter.out.academy;

import com.lumie.auth.api.AuthService;
import com.lumie.auth.api.AuthService.NamedAccount;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.AssistantStudentData;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class SemanticStudentIdentityLookup {
    private static final int MAX_ACCOUNTS = 1000;
    private static final int MAX_CHOICES = 20;

    private final AuthService auth;
    private final StudentService students;

    public record Matches(List<AssistantStudentData> students, boolean complete) {
        public Matches {
            students = List.copyOf(students);
        }
    }

    public Matches findExact(String name, List<Long> allowedStudentIds) {
        if (allowedStudentIds != null && allowedStudentIds.isEmpty()) return new Matches(List.of(), true);
        var accounts = auth.findAccountsByDisplayName(name, MAX_ACCOUNTS + 1);
        if (accounts.size() > MAX_ACCOUNTS) return new Matches(List.of(), false);
        if (accounts.isEmpty()) return new Matches(List.of(), true);

        var names = accounts.stream().collect(Collectors.toMap(NamedAccount::userId, NamedAccount::name));
        var identities = students.findActiveAssistantIdentitiesByAccountIds(
                accounts.stream().map(NamedAccount::userId).toList(), allowedStudentIds, MAX_CHOICES + 1);
        if (identities.size() > MAX_CHOICES) return new Matches(List.of(), false);
        return new Matches(identities.stream()
                .map(row -> new AssistantStudentData(row.studentId(), names.get(row.userId()), true))
                .toList(), true);
    }

    public Optional<AssistantStudentData> current(long studentId) {
        return students.findActiveAssistantIdentity(studentId)
                .filter(row -> Long.valueOf(studentId).equals(row.studentId()))
                .flatMap(row -> auth.getUserDisplayName(row.userId())
                        .map(name -> new AssistantStudentData(row.studentId(), name, true)));
    }
}
