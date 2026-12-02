package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticTurnRequests.IdentityKind;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.port.out.IdentityNameLookupPort;
import com.lumie.student.api.StudentService;
import com.lumie.classroom.api.ClassService;
import com.lumie.exam.api.ExamService;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.common.tenant.TenantContextHolder;
import java.util.List;
import java.util.Locale;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SemanticIdentityNameLookupAdapter implements IdentityNameLookupPort {
    private final SemanticStudentIdentityLookup students;
    private final ClassService classes;
    private final ExamService exams;
    private final AssignmentService assignments;

    @Override public NameMatches lookup(IdentityKind kind,String text,AccessScope current) {
        if (!current.complete() || !List.of("OWNER","MANAGER","INSTRUCTOR").contains(current.role())) return NameMatches.incomplete();
        String slug=TenantContextHolder.getRequiredTenant();
        boolean restricted=current.role().equals("INSTRUCTOR");
        var studentIds=restricted?current.studentIds():null;
        var classIds=restricted?current.classIds():null;
        return switch(kind) {
            case STUDENT -> {
                var result=students.findExact(text,studentIds);
                yield result==null?NameMatches.incomplete()
                        :names(result.students(),result.students().size(),result.complete(),StudentService.AssistantStudentData::id,StudentService.AssistantStudentData::studentName,text);
            }
            case CLASS -> {
                var result=classes.findExactAssistantClasses(slug,text,classIds);
                yield result==null?NameMatches.incomplete():names(result.classes(),result.totalCount(),result.complete(),ClassService.AssistantClassMatch::id,ClassService.AssistantClassMatch::name,text);
            }
            case EXAM -> {
                var result=exams.findExactAssistantExams(slug,text,studentIds);
                yield result==null?NameMatches.incomplete():names(result.exams(),result.totalCount(),true,ExamService.AssistantExamDescriptor::id,ExamService.AssistantExamDescriptor::name,text);
            }
            case ASSIGNMENT -> {
                var result=assignments.findExactAssistantAssignments(slug,text,classIds,studentIds);
                yield result==null?NameMatches.incomplete():names(result.assignments(),result.totalCount(),result.complete(),AssignmentService.AssistantAssignmentDescriptor::id,AssignmentService.AssistantAssignmentDescriptor::name,text);
            }
        };
    }

    private <T> NameMatches names(List<T> rows,long total,boolean complete,Function<T,Long> identity,Function<T,String> display,String text) {
        if (!complete || total<0 || total>20 || rows.size()!=total) return NameMatches.incomplete();
        var ids=new HashSet<Long>();var names=new LinkedHashSet<String>();
        String exact=text.strip().toLowerCase(Locale.ROOT);
        for (T row:rows) {
            Long id=identity.apply(row);String name=display.apply(row);
            if (id==null || id<=0 || !ids.add(id) || name==null || name.isBlank() || name.length()>200
                    || !name.toLowerCase(Locale.ROOT).equals(exact)) return NameMatches.incomplete();
            names.add(name);
        }
        return new NameMatches(List.copyOf(names),true);
    }
}
