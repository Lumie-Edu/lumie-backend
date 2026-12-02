package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.*;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.service.SemanticReferenceResolver;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.api.ExamChatbotService;
import com.lumie.exam.api.ExamChatbotService.GradeMode;
import com.lumie.exam.api.ExamService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class SemanticExamDetailsReader implements SemanticDomainReader {
    private final ExamService exams;
    private final ExamChatbotService details;
    private final SemanticReferenceResolver resolver;

    private enum Operation {
        PURPOSE("exam_purpose", Slot.EXAM, Kind.EXAM, Identified.class),
        GRADE("exam_grade_projection", Slot.EXAM, Kind.EXAM, ExamGradeEvidence.class),
        PASS("exam_pass_status", Slot.EXAM, Kind.EXAM, ExamPassEvidence.class),
        OMR("omr_job_status", Slot.GRADING_JOB, Kind.GRADING_JOB, OmrJobEvidence.class),
        DUPLICATE("omr_duplicate_policy", null, null, Identified.class),
        IDENTITY_LINK_POLICY("omr_identity_link_policy", null, null, Identified.class),
        REPORT("exam_report_download", Slot.REPORT_JOB, Kind.REPORT_JOB, ReportDownloadEvidence.class);

        private final String population;
        private final Slot slot;
        private final Kind kind;
        private final Class<? extends Values> valueType;

        Operation(String population, Slot slot, Kind kind, Class<? extends Values> valueType) {
            this.population = population;
            this.slot = slot;
            this.kind = kind;
            this.valueType = valueType;
        }
    }

    @Override public Set<Class<? extends SemanticQuery>> queryTypes() {
        return Set.of(PurposeExam.class, ExamGradeProjection.class, ExamPassStatus.class,
                OmrJobStatus.class, OmrIdentityLinkPolicy.class, OmrDuplicatePolicy.class,
                ReportDownload.class);
    }
    @Override public Class<? extends Values> valueType(SemanticQuery query) { return requireOperation(query).valueType; }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        var operation = requireOperation(query);
        var slot = operation.slot == null ? null : new PendingSlot(taskIndex, operation.slot, 0);
        if (!canAccess(scope)) return Material.limited(slot);
        if (operation.slot == null) return Material.ready(operation.population, List.of());
        if (query instanceof ExamPassStatus pass && pass.score() == null) return Material.missing(slot);
        var resolved = resolver.resolve(target(query), slot, operation.kind, false, state,
                name -> matches(query, operation, name), reference -> current(query, operation, reference.id()));
        if (resolved.unresolved() != null) return resolved.unresolved();
        return Material.ready(operation.population,
                resolved.resources().stream().map(reference -> new Binding(slot, reference)).toList());
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population, List<CanonicalReference> references, AccessScope scope) {
        var operation = operation(query);
        if (operation == null || !canAccess(scope) || !operation.population.equals(population)) return false;
        if (operation.slot == null) return references.isEmpty();
        return references.size() == 1 && authorizeReference(query, references.getFirst(), scope);
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        var operation = operation(query);
        return operation != null && canAccess(scope) && operation.kind == reference.kind()
                && current(query, operation, reference.id()).isPresent();
    }

    @Override
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope)) throw denied();
        var query = plan.query();
        var operation = requireOperation(query);
        var now = Instant.now();
        long id = operation.slot == null ? 0 : plan.resources().getFirst().resource().id();
        Values values = switch (operation) {
            case PURPOSE -> details.purposeExam(id, purpose((PurposeExam) query))
                    .map(row -> new Identified(row.name(), row.purpose().name(), List.of()))
                    .orElseThrow(SemanticExamDetailsReader::denied);
            case GRADE -> gradeProjection(id, (ExamGradeProjection) query);
            case PASS -> passStatus(id, (ExamPassStatus) query);
            case OMR -> details.omrStatus(id).map(row ->
                            new OmrJobEvidence(row.state(), row.total(), row.processed(), row.succeeded(), row.failed(), row.saved()))
                    .orElseThrow(SemanticExamDetailsReader::denied);
            case IDENTITY_LINK_POLICY -> new Identified("OMR 학생 연결", "EXACT_IDENTITY_REQUIRED", List.of());
            case DUPLICATE -> new Identified("OMR 답안지", "SHARED_EXAM_STUDENT_RESULT", List.of());
            case REPORT -> reportDownload(id, now);
        };
        boolean complete = !(values instanceof ExamGradeEvidence grades) || !grades.truncated();
        return new Result(query.metric(), query, operation.population, plan.resources(), values, scope, now, complete);
    }

    @Override
    public String render(Result result) {
        var operation = requireOperation(result.query());
        String label = result.resources().isEmpty() ? "" : result.resources().getFirst().resource().label();
        return switch (operation) {
            case PURPOSE -> renderPurpose((Identified) result.values());
            case GRADE -> renderGrade(label, (ExamGradeEvidence) result.values());
            case PASS -> renderPass(label, (ExamPassEvidence) result.values());
            case OMR -> renderOmrJob(label, (OmrJobEvidence) result.values());
            case IDENTITY_LINK_POLICY -> "비슷한 전화번호만으로 OMR 답안을 학생에게 연결할 수 없습니다. "
                    + "답안지의 번호를 확인하거나 정정한 뒤, 같은 학원에서 번호가 정확히 일치하는 재원 학생을 확인해 주세요. "
                    + "번호나 학생을 확정할 수 없으면 답안을 미연결 상태로 유지합니다.";
            case DUPLICATE -> "OMR 답안지 두 장이 올라온 것만으로 두 번 응시했다고 볼 수 없습니다. "
                    + "같은 시험에 동일 학생으로 연결된 답안은 공식 성적 한 건으로 관리됩니다. "
                    + "특정 답안의 반영 여부를 확인하려면 시험과 연결된 대상을 확인해야 합니다.";
            case REPORT -> renderReport(label, (ReportDownloadEvidence) result.values());
        };
    }

    private SemanticReferenceResolver.Matches matches(SemanticQuery query, Operation operation, String name) {
        if (operation == Operation.PURPOSE) {
            var rows = details.findPurposeExams(name, purpose((PurposeExam) query));
            return new SemanticReferenceResolver.Matches(rows.stream().map(this::purposeResource).toList(), rows.size() <= 20);
        }
        if (operation.kind == Kind.EXAM) {
            var matches = exams.findExactChatbotExams(TenantContextHolder.getRequiredTenant(), name, null);
            var resources = matches.exams().stream().map(this::examResource).toList();
            return new SemanticReferenceResolver.Matches(resources, matches.totalCount() == resources.size() && resources.size() <= 20);
        }
        String prefix = operation == Operation.OMR ? "J" : "RJ";
        var resources = publicJobId(name, prefix).flatMap(id -> current(query, operation, id)).stream().toList();
        return new SemanticReferenceResolver.Matches(resources, true);
    }

    private Optional<Resource> current(SemanticQuery query, Operation operation, long id) {
        return switch (operation) {
            case PURPOSE -> details.purposeExam(id, purpose((PurposeExam) query)).map(this::purposeResource);
            case GRADE, PASS -> exams.getChatbotExam(TenantContextHolder.getRequiredTenant(), id, null)
                    .map(this::examResource);
            case OMR -> details.omrJobExists(id) ? Optional.of(jobResource(Kind.GRADING_JOB, id, "J")) : Optional.empty();
            case REPORT -> details.reportJobExists(id) ? Optional.of(jobResource(Kind.REPORT_JOB, id, "RJ")) : Optional.empty();
            case DUPLICATE, IDENTITY_LINK_POLICY -> Optional.empty();
        };
    }

    private ExamGradeEvidence gradeProjection(long id, ExamGradeProjection query) {
        var mode = query.gradingType() == null ? null : GradeMode.valueOf(query.gradingType().name());
        return details.gradeProjection(id, mode, query.scale(), query.score(), query.maxScore())
                .map(row -> new ExamGradeEvidence(row.outcome(), row.mode(), row.scale(), row.maximumScore(),
                        row.betterGradeMinimum(), row.hypothetical(), row.truncated(), row.rows()))
                .orElseThrow(SemanticExamDetailsReader::denied);
    }

    private ExamPassEvidence passStatus(long id, ExamPassStatus query) {
        if (query.score() == null) throw new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID);
        return details.passStatus(id, query.score())
                .map(row -> new ExamPassEvidence(row.outcome(), row.score(), row.threshold(), row.matchingResultCount()))
                .orElseThrow(SemanticExamDetailsReader::denied);
    }

    private ReportDownloadEvidence reportDownload(long id, Instant now) {
        return details.reportArchive(id).map(row -> {
            String path = row.availableAt(now)
                    ? "/api/v1/exams/" + row.examId() + "/reports/jobs/" + row.jobId() + "/download" : null;
            return new ReportDownloadEvidence(row.state(), path, row.expiresAt());
        }).orElseThrow(SemanticExamDetailsReader::denied);
    }

    private static String renderPurpose(Identified value) {
        return "등록된 시험입니다. " + value.name() + ("ASSIGNMENT".equals(value.category())
                ? "은 과제용 시험으로 일반 시험 관리 목록에 표시되지 않습니다." : "은 시험 관리 목록에 등록되어 있습니다.");
    }

    private static String renderGrade(String label, ExamGradeEvidence value) {
        return switch (value.outcome()) {
            case NOT_GRADED -> label + "은 학업 등급을 산출하는 시험 유형이 아닙니다.";
            case MAXIMUM_MISMATCH -> label + "의 등록된 만점은 " + value.maximumScore() + "점입니다. 입력한 만점을 확인해 주세요.";
            case AVAILABLE -> {
                String mode = value.mode() == GradeMode.ABSOLUTE ? "절대" : "상대";
                String heading = label + " · " + mode + value.scale() + "등급"
                        + (value.hypothetical() ? " 시뮬레이션 (저장된 설정 유지)" : " 기준")
                        + (value.maximumScore() == null ? "" : " · 만점 " + value.maximumScore() + "점");
                if (value.rows().isEmpty()) yield heading + " · 해당 공식 성적이 없습니다.";
                String display = value.rows().stream().map(row -> row.score() + "점 → " + row.grade()
                        + "등급 (" + row.resultCount() + "명)").collect(Collectors.joining(", "));
                String method = value.mode() == GradeMode.RELATIVE
                        ? " · 상대 등급은 더 높은 점수의 비율로 계산하며 동점은 같은 등급입니다."
                        : " · 절대 등급은 환산 없이 원점수로 계산합니다.";
                String cutoff = value.betterGradeMinimum() == null ? "" : " " + (value.rows().getFirst().grade() - 1)
                        + "등급 하한은 " + value.betterGradeMinimum() + "점입니다.";
                String truncated = value.truncated() ? " · 조회 한도에 따라 일부 점수만 표시했습니다." : "";
                yield heading + " · " + display + method + cutoff + truncated;
            }
        };
    }

    private static String renderPass(String label, ExamPassEvidence value) {
        String heading = label + " · 공식 " + value.score() + "점";
        return switch (value.outcome()) {
            case NOT_PASS_FAIL -> label + "은 합격·불합격 시험 유형이 아닙니다.";
            case NO_MATCH -> heading + " 결과를 확인할 수 없습니다.";
            case NO_RECORDED_THRESHOLD -> heading + " 결과는 있으나 저장된 합격 기준이 없어 합격 여부를 판정할 수 없습니다.";
            case PASSED -> heading + " · 기준 " + value.threshold() + "점 · 합격 (" + value.matchingResultCount() + "명)";
            case FAILED -> heading + " · 기준 " + value.threshold() + "점 · 불합격 (" + value.matchingResultCount() + "명)";
        };
    }

    private static String renderOmrJob(String label, OmrJobEvidence value) {
        String state = switch (value.state()) {
            case PENDING -> "대기";
            case PROCESSING -> "진행 중";
            case COMPLETED -> "완료";
            case FAILED -> "실패";
        };
        String result = label + " 채점 " + state + " · 처리 " + value.processed() + "/" + value.total()
                + "장 · 성공 " + value.succeeded() + "장 · 실패 " + value.failed()
                + "장 · 저장된 공식 성적 " + value.saved() + "건";
        return value.state() == ExamChatbotService.JobState.FAILED
                ? result + " · 채점 실패만으로 학생 점수를 0점으로 판정할 수 없습니다." : result;
    }

    private static String renderReport(String label, ReportDownloadEvidence value) {
        if (value.expiresAt() != null && !value.expiresAt().isAfter(Instant.now())) {
            return label + " 리포트 다운로드 기간이 지났습니다.";
        }
        if (value.downloadPath() != null) return label + " 리포트 다운로드: " + value.downloadPath();
        return label + " 리포트에 다운로드할 수 있는 완료 파일이 없습니다.";
    }

    private Resource purposeResource(ExamChatbotService.ExamReference row) {
        return new Resource(Kind.EXAM, row.id(), row.name(), List.of(row.purpose().name()));
    }

    private Resource examResource(ExamService.ChatbotExamDescriptor row) {
        return new Resource(Kind.EXAM, row.id(), row.name(),
                row.createdAt() == null ? List.of(row.category()) : List.of(row.category(), "등록: " + row.createdAt()));
    }

    private static Resource jobResource(Kind kind, long id, String prefix) {
        return new Resource(kind, id, prefix + id, List.of());
    }

    private static Optional<Long> publicJobId(String reference, String prefix) {
        String digits = reference.regionMatches(true, 0, prefix, 0, prefix.length())
                ? reference.substring(prefix.length()) : reference;
        if (digits.isEmpty() || digits.length() > 19 || !digits.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return Optional.empty();
        }
        try {
            long id = Long.parseLong(digits);
            return id > 0 ? Optional.of(id) : Optional.empty();
        } catch (NumberFormatException outsideLongRange) {
            return Optional.empty();
        }
    }

    private static Target target(SemanticQuery query) {
        return switch (query) {
            case PurposeExam item -> item.exam();
            case ExamGradeProjection item -> item.exam();
            case ExamPassStatus item -> item.exam();
            case OmrJobStatus item -> item.gradingJob();
            case ReportDownload item -> item.reportJob();
            default -> null;
        };
    }

    private static ExamChatbotService.ExamPurpose purpose(PurposeExam query) {
        return ExamChatbotService.ExamPurpose.valueOf(query.purpose().name());
    }

    private static Operation operation(SemanticQuery query) {
        return switch (query) {
            case PurposeExam ignored -> Operation.PURPOSE;
            case ExamGradeProjection ignored -> Operation.GRADE;
            case ExamPassStatus ignored -> Operation.PASS;
            case OmrJobStatus ignored -> Operation.OMR;
            case OmrIdentityLinkPolicy ignored -> Operation.IDENTITY_LINK_POLICY;
            case OmrDuplicatePolicy ignored -> Operation.DUPLICATE;
            case ReportDownload ignored -> Operation.REPORT;
            default -> null;
        };
    }

    private static Operation requireOperation(SemanticQuery query) {
        var operation = operation(query);
        if (operation == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        return operation;
    }

    private static boolean canAccess(AccessScope scope) {
        return scope.complete() && List.of("OWNER", "MANAGER").contains(scope.role());
    }

    private static AiException denied() {
        return new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
    }
}
