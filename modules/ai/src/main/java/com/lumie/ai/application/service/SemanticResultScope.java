package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import java.util.Set;

/** Checks that returned values stay inside the plan's authorized cohort. */
final class SemanticResultScope {

    private SemanticResultScope() {
    }

    static boolean matches(ResolvedPlan plan,AccessScope current,Result result) {
        var applied=result.authorization();
        if (applied==null || !current.covers(applied) || !current.role().equals(applied.role())
                || applied.classIds().stream().distinct().count()!=applied.classIds().size()
                || applied.studentIds().stream().distinct().count()!=applied.studentIds().size()) return false;
        var classes=plan.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.CLASS).map(Resource::id).collect(java.util.stream.Collectors.toSet());
        if (plan.query() instanceof SemanticQuery.FindStudent) {
            plan.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.STUDENT)
                    .flatMap(ref -> ref.disclosedClassIds().stream()).forEach(classes::add);
            if (current.role().equals("INSTRUCTOR") && !result.hasVerifiedStudentDisclosure()) return false;
        }
        var students=plan.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.STUDENT).map(Resource::id).collect(java.util.stream.Collectors.toSet());
        if (plan.resources().isEmpty()) return current.equals(applied);
        if (!classes.equals(Set.copyOf(applied.classIds()))) return false;
        if (!students.isEmpty() && !students.equals(Set.copyOf(applied.studentIds()))) return false;
        if (result.values() instanceof Students rows) {
            return rows.totalCount()==applied.studentIds().size()
                    && rows.students().stream().allMatch(row -> applied.studentIds().contains(row.id()))
                    && rows.students().stream().map(StudentRow::id).distinct().count()==rows.students().size();
        }
        if (plan.query() instanceof SemanticQuery.ClassMembers members && members.countOnly()
                && result.values() instanceof Count count) {
            return current.role().equals("INSTRUCTOR")
                    ? count.count() == applied.studentIds().size()
                    : applied.studentIds().isEmpty();
        }
        if (plan.query() instanceof SemanticQuery.DistinctStudents && result.values() instanceof Count count) {
            return count.count()==applied.studentIds().size();
        }
        if (result.values() instanceof SubmissionStats submission) {
            return submission.recipientCount()==applied.studentIds().size()
                    && submission.unsubmitted().stream().allMatch(row -> applied.studentIds().contains(row.id()));
        }
        if (result.values() instanceof StudentScores scores) {
            var exams=plan.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.EXAM).map(Resource::id).collect(java.util.stream.Collectors.toSet());
            return scores.studentId()!=null && students.equals(Set.of(scores.studentId())) && scores.totalCount()>=scores.scores().size()
                    && (exams.isEmpty() || scores.scores().stream().allMatch(row -> exams.contains(row.examId())));
        }
        return true;
    }
}
