package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.service.SemanticReferenceResolver;
import com.lumie.classroom.api.ClassService;
import com.lumie.exam.api.ExamService;
import com.lumie.student.api.StudentService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import java.util.List;
import java.util.ArrayList;
import java.util.Optional;
import java.time.Instant;
import java.util.Set;

@Component
public class SemanticStudentReader implements SemanticDomainReader {
    private final StudentService students;
    private final SemanticStudentIdentityLookup identities;
    private final ClassService classes;
    private final ExamService exams;
    private final SemanticReferenceResolver resolver;
    private final int pageSize;
    public SemanticStudentReader(StudentService students,SemanticStudentIdentityLookup identities,ClassService classes,ExamService exams,SemanticReferenceResolver resolver,
            @Value("${lumie.ai.chatbot.page-size:50}") int pageSize) {
        if (pageSize<1 || pageSize>50) throw new IllegalArgumentException("Invalid assistant page size");
        this.students=students;this.identities=identities;this.classes=classes;this.exams=exams;this.resolver=resolver;this.pageSize=pageSize;
    }
    @Override public Set<Class<? extends SemanticQuery>> queryTypes() {
        return Set.of(SemanticQuery.FindStudent.class, SemanticQuery.StudentScores.class);
    }
    @Override public Class<? extends Values> valueType(SemanticQuery query) { return query instanceof SemanticQuery.FindStudent?Identified.class:StudentScores.class; }
    @Override public Material prepare(SemanticQuery query,int index,AccessScope scope,SemanticConversationState state) {
        if (!supports(query)) throw new AiException(AiErrorCode.INVALID_TOOL);
        var target=studentTarget(query);
        var mention=target==null?null:new SemanticQuery.Target(target.name(),target.fromContext());
        var slot=new PendingSlot(index,Slot.STUDENT,0);
        String slug=TenantContextHolder.getRequiredTenant();
        var resolved=resolver.resolve(mention,slot,Kind.STUDENT,false,state,name -> {
            List<Long> allowed=permissions(scope);
            if (target.className()!=null) {
                var matches=classes.findExactChatbotClasses(slug,target.className(),scope.role().equals("INSTRUCTOR")?scope.classIds():null);
                if (matches.totalCount()>20 || !matches.complete()) return new SemanticReferenceResolver.Matches(List.of(),false);
                var ids=matches.classes().stream().map(ClassService.ChatbotClassMatch::id).toList();
                allowed=ids.isEmpty()?List.of():classes.getChatbotCurrentCohort(slug,ids,allowed).studentIds();
            }
            var matches=identities.findExact(name,allowed);
            if (!matches.complete()) return new SemanticReferenceResolver.Matches(List.of(),false);
            var candidates=matches.students();
            var ids=candidates.stream().map(StudentService.ChatbotStudentData::id).toList();
            var memberships=ids.isEmpty() || target.className()==null || query instanceof SemanticQuery.StudentScores
                    ?List.<ClassService.EnrolledClassData>of():classes.getEnrolledClassesForStudents(slug,ids);
            var refs=candidates.stream().map(row -> {
                var visible=memberships.stream()
                    .filter(membership -> membership.studentId().equals(row.id()))
                    .filter(membership -> !scope.role().equals("INSTRUCTOR") || scope.classIds().contains(membership.classId()))
                    .toList();
                return new Resource(Kind.STUDENT,row.id(),row.studentName(),visible.stream()
                    .map(ClassService.EnrolledClassData::className).distinct().sorted().toList(),visible.stream()
                    .map(ClassService.EnrolledClassData::classId).distinct().sorted().toList());
            }).toList();
            return new SemanticReferenceResolver.Matches(refs,true);
        },ref -> permitsStudent(query,ref.id(),scope)
                ?identities.current(ref.id()).map(row -> new Resource(Kind.STUDENT,row.id(),row.studentName(),List.of()))
                :Optional.empty());
        if (resolved.unresolved()!=null) {
            if (target!=null && target.className()==null && !target.fromContext()
                    && resolved.unresolved().resolution()==Resolution.SELECTION) return Material.missing(slot);
            return resolved.unresolved();
        }
        var refs=new ArrayList<Binding>();
        resolved.resources().forEach(ref -> refs.add(new Binding(slot,ref)));
        if (query instanceof SemanticQuery.StudentScores scores && scores.exam()!=null) {
            var examSlot=new PendingSlot(index,Slot.EXAM,0);
            var exam=resolver.resolve(scores.exam(),examSlot,Kind.EXAM,false,state,name -> {
                var matches=exams.findExactChatbotExams(slug,name,permissions(scope));
                return new SemanticReferenceResolver.Matches(matches.exams().stream().map(row -> new Resource(Kind.EXAM,row.id(),row.name(),
                        row.createdAt()==null?List.of():List.of("등록: "+row.createdAt()))).toList(),matches.totalCount()<=20 && matches.exams().size()==matches.totalCount());
            },ref -> exams.getChatbotExam(slug,ref.id(),permissions(scope)).map(row -> new Resource(Kind.EXAM,row.id(),row.name(),List.of())));
            if (exam.unresolved()!=null) return exam.unresolved();
            exam.resources().forEach(ref -> refs.add(new Binding(examSlot,ref)));
        }
        return Material.ready(query instanceof SemanticQuery.FindStudent?"student_identity":"student_exam_results",refs);
    }
    private SemanticQuery.StudentTarget studentTarget(SemanticQuery query) {
        return query instanceof SemanticQuery.FindStudent find?find.student():((SemanticQuery.StudentScores)query).student();
    }
    private List<Long> permissions(AccessScope scope) { return scope.role().equals("INSTRUCTOR")?scope.studentIds():null; }
    private boolean permitsStudent(SemanticQuery query,long id,AccessScope scope) {
        if (scope.role().equals("INSTRUCTOR") && !scope.studentIds().contains(id)) return false;
        String slug=TenantContextHolder.getRequiredTenant();
        boolean active=students.findActiveChatbotIdentity(id)
                .filter(row -> Long.valueOf(id).equals(row.studentId())).isPresent();
        if (!active) return false;
        var mention=studentTarget(query);
        if (mention==null || mention.className()==null) return true;
        return classes.getEnrolledClassesForStudents(slug,List.of(id)).stream()
                .anyMatch(membership -> Long.valueOf(id).equals(membership.studentId())
                        && membership.className().equalsIgnoreCase(mention.className())
                        && (!scope.role().equals("INSTRUCTOR") || scope.classIds().contains(membership.classId())));
    }
    @Override public boolean authorizeCanonical(SemanticQuery query,String population,List<CanonicalReference> references,AccessScope scope) {
        String expected=query instanceof SemanticQuery.FindStudent?"student_identity":"student_exam_results";
        return supports(query) && expected.equals(population) && references.stream().anyMatch(ref -> ref.kind()==Kind.STUDENT)
                && references.stream().allMatch(ref -> authorizeReference(query,ref,scope));
    }
    @Override public boolean authorizeReference(SemanticQuery query,CanonicalReference target,AccessScope scope) {
        if (!supports(query)) return false;
        return switch(target.kind()) {
            case STUDENT -> permitsStudent(query,target.id(),scope);
            case EXAM -> query instanceof SemanticQuery.StudentScores && exams.getChatbotExam(TenantContextHolder.getRequiredTenant(),target.id(),permissions(scope))
                    .filter(exam -> Long.valueOf(target.id()).equals(exam.id())).isPresent();
            default -> false;
        };
    }
    private boolean displayAllowed(Resource resource,AccessScope scope) {
        if (resource.kind()!=Kind.STUDENT || !scope.role().equals("INSTRUCTOR")) return true;
        return (resource.disambiguators().isEmpty() || !resource.disclosedClassIds().isEmpty())
                && scope.classIds().containsAll(resource.disclosedClassIds());
    }
    @Override public boolean authorizeTarget(SemanticQuery query,Binding target,AccessScope scope) {
        return authorizeReference(query,CanonicalReference.from(target.resource()),scope) && displayAllowed(target.resource(),scope);
    }
    @Override public Optional<TargetHint> projectModelTarget(SemanticQuery query,Binding target,AccessScope scope) {
        if (!authorizeReference(query,CanonicalReference.from(target.resource()),scope)) return Optional.empty();
        var slot=target.slot();var resource=target.resource();
        return Optional.of(new TargetHint(slot.taskIndex(),slot.slot(),slot.ordinal(),resource.label(),
                displayAllowed(resource,scope)?resource.disambiguators():List.of()));
    }
    @Override public boolean authorize(ResolvedPlan plan,AccessScope scope) {
        return SemanticDomainReader.super.authorize(plan,scope)
                && plan.resources().stream().allMatch(binding -> displayAllowed(binding.resource(),scope));
    }
    @Override public Result read(ResolvedPlan plan,AccessScope scope) {
        if (!authorize(plan,scope)) throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        var student=plan.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.STUDENT).findFirst().orElseThrow();
        var applied=new AccessScope(scope.tenantId(),scope.actorId(),scope.role(),
                plan.query() instanceof SemanticQuery.FindStudent?student.disclosedClassIds():List.of(),List.of(student.id()),true);
        if (plan.query() instanceof SemanticQuery.FindStudent) {
            return new Result(plan.query().metric(),plan.query(),plan.population(),plan.resources(),new Identified(student.label(),"STUDENT",student.disambiguators()),applied,Instant.now(),true);
        }
        var query=(SemanticQuery.StudentScores)plan.query();
        Long examId=plan.resources().stream().map(Binding::resource).filter(ref -> ref.kind()==Kind.EXAM).map(Resource::id).findFirst().orElse(null);
        var scores=new java.util.LinkedHashMap<Long,ScoreRow>();
        Long total=null;
        boolean more=false;
        int last=query.page();
        for (int page=query.page();page<=3;page++) {
            var batch=exams.getChatbotStudentHistory(TenantContextHolder.getRequiredTenant(),student.id(),examId,page,pageSize);
            if (batch.page()!=page || batch.size()!=pageSize || (total!=null && total!=batch.totalCount())) throw mismatch();
            total=batch.totalCount();
            for (var row:batch.scores()) {
                if (row.studentId()==null || student.id()!=row.studentId() || (examId!=null && !examId.equals(row.examId()))) throw mismatch();
                var value=new ScoreRow(row.examId(),row.examName(),row.score(),row.grade(),row.passed(),row.category(),row.asOf());
                var prior=scores.putIfAbsent(row.examId(),value);
                if (prior!=null && !prior.equals(value)) throw mismatch();
            }
            last=page;more=batch.hasMore();if (!more) break;
        }
        if (total==null || (!more && scores.size()!=Math.max(0,total-query.page()*(long)pageSize))) throw mismatch();
        var value=new StudentScores(student.id(),student.label(),List.copyOf(scores.values()),total,more,more && last==3);
        return new Result(query.metric(),query,plan.population(),plan.resources(),value,applied,Instant.now(),!more);
    }
    @Override public String render(Result result) {
        if (result.query() instanceof SemanticQuery.FindStudent && result.values() instanceof Identified value) return "확인한 학생: "+value.name()+(value.details().isEmpty()?"":" · "+String.join(", ",value.details()));
        if (!(result.query() instanceof SemanticQuery.StudentScores) || !(result.values() instanceof StudentScores values)) throw mismatch();
        if (values.scores().isEmpty()) return values.studentName()+" 학생의 요청한 성적 기록이 없습니다.";
        String text=values.studentName()+" 학생 성적: "+values.scores().stream().map(row -> row.examName()+" "+row.score()+"점"
                +(row.grade()==null?" · 학업 등급 산출 불가":" · "+row.grade()+"등급")
                +(row.passed()==null?"":row.passed()?" · P":" · NP")).collect(java.util.stream.Collectors.joining("\n"));
        if (values.truncated()) text+="\n성적 기록 일부이며 안전 조회 한도에 도달했습니다. 조회 조건을 좁혀 다시 요청해 주세요.";
        return text;
    }
    private static AiException mismatch() { return new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH); }
}
