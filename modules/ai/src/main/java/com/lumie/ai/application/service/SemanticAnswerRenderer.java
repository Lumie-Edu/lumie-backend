package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticPendingField;
import com.lumie.ai.application.dto.request.ChatbotConfirmationCommand.Action;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.*;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticConversationState.Slot;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.ai.domain.exception.AiErrorCode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Function;

/** Pure answer composition. The execution service authorizes evidence before delegating here. */
final class SemanticAnswerRenderer {
    private final Function<Result,String> formatEvidence;
    SemanticAnswerRenderer(Function<Result,String> formatEvidence) {
        this.formatEvidence=java.util.Objects.requireNonNull(formatEvidence);
    }
    static List<ChoiceView> choiceViews(List<Notice> notices) {
        return notices.stream().filter(notice -> notice.resolution()==Resolution.SELECTION)
                .flatMap(notice -> notice.choices().stream())
                .map(choice -> new ChoiceView(choice.handle(),choice.resource().label(),choice.resource().disambiguators())).toList();
    }
    private String noticeText(Notice notice) {
        String target=notice.slot()==null ? "대상" : switch(notice.slot().slot()) {
            case STUDENT -> "학생";
            case EXAM -> "시험";
            case ASSIGNMENT -> "과제";
            case CLASS,CLASSES,CLASS_SCOPE -> "반";
            case ANNOUNCEMENT -> "공지";
            case QNA -> "질문";
            case GRADING_JOB -> "OMR 채점 작업";
            case REPORT_JOB -> "성적표 생성 작업";
        };
        String targetObject=notice.slot()!=null && notice.slot().slot()==Slot.ANNOUNCEMENT
                ? "공지를" : target+"을";
        var student=switch(notice.query()) {
            case SemanticQuery.FindStudent find -> find.student();
            case SemanticQuery.StudentScores scores -> scores.student();
            case null, default -> null;
        };
        return switch(notice.resolution()) {
            case MISSING -> {
                var targetPrompt=readTargetPrompt(notice.query());
                if (targetPrompt!=null) yield targetPrompt;
                yield notice.slot()!=null && notice.slot().slot()==Slot.STUDENT
                        && student!=null && student.name()!=null && student.className()==null
                        ? "같은 이름의 학생이 여러 명입니다. 조회할 학생의 반을 알려 주세요."
                        : "조회할 "+target+"의 이름을 알려 주세요.";
            }
            case NOT_FOUND -> "일치하는 "+targetObject+" 찾지 못했습니다. 이름을 확인해 주세요.";
            case SELECTION -> "조회할 "+targetObject+" 선택해 주세요.";
            case LIMITED -> "현재 권한 또는 안전 조회 범위로 요청한 대상을 조회할 수 없습니다.";
            case EXHAUSTED -> "현재 확인 가능한 범위에서 이어서 조회할 페이지가 없습니다. 조회 조건을 좁혀 다시 요청해 주세요.";
            case READY -> throw invalid();
        };
    }
    static String readTargetPrompt(SemanticQuery query) {
        return switch(query) {
            case SemanticQuery.ClassMembers members when members.countOnly() -> "수강생 수를 확인할 반 이름을 알려 주세요.";
            case SemanticQuery.DistinctStudents group -> group.classes().isEmpty()
                    ? "합산할 반 이름을 두 개 이상 알려 주세요." : "합산에 포함할 반 이름을 확인해 주세요.";
            case SemanticQuery.AnnouncementAudience ignored -> "공개 범위를 확인할 공지 이름을 알려 주세요.";
            case SemanticQuery.AnnouncementReaderCount ignored -> "열람 인원을 확인할 공지 이름을 알려 주세요.";
            case SemanticQuery.QnaAnswerStatus ignored -> "답변 상태를 확인할 질문 제목을 알려 주세요.";
            case SemanticQuery.QnaSummary ignored -> "요약할 질문 제목을 알려 주세요.";
            case null, default -> null;
        };
    }

    Answer readTargetClarification(String prompt) {
        return new Answer(2,"clarification",prompt,null,null,null,null,null);
    }
    Answer conditionClarification(SemanticPendingField field) {
        String text=switch(field) {
            case SCORE -> "등급을 확인할 원점수를 알려 주세요.";
            case MAX_SCORE -> "시험의 만점을 알려 주세요.";
            case SCALE -> "5등급제와 9등급제 중 어느 기준인지 알려 주세요.";
            case SCORE_PREDICATE -> "몇 점 미만인 성적을 확인할까요?";
            case MIN_AGE_HOURS -> "몇 시간 넘게 답변을 기다린 질문을 확인할까요?";
            case ACTIVE_STAFF_ONLY -> "현재 조회 가능한 범위는 활성 직원입니다. 활성 직원만 집계할까요?";
            case TENANT_READ_DETAIL -> "현재 학원의 식별 정보, 표시 이름, 로고 중 무엇을 확인할까요?";
            case AUTH_READ_DETAIL -> "로그인한 내 계정의 역할과 표시 이름 중 무엇을 확인할까요?";
            case ASSIGNMENT_NAME -> "조회할 과제명을 알려 주세요.";
            case ASSIGNMENT_REF -> "조회할 과제 ID를 숫자로 알려 주세요.";
            case ASSIGNMENT_AS_OF -> "기준 시각을 시간대까지 알려 주세요. 형식은 YYYY-MM-DDThh:mm:ss+09:00입니다.";
            case ASSIGNMENT_STUDENT_REF -> "제출 점수를 확인할 학생 ID를 숫자로 알려 주세요.";
            case SCHEDULE_DAY -> "매주 어느 요일에 이 대화에서 알림을 받을까요?";
            case SCHEDULE_TIME -> "한국 시간으로 몇 시에 알림을 받을까요?";
            case SCHEDULE_TEXT -> "이 대화에 남길 알림 문구를 따옴표로 알려 주세요.";
        };
        return new Answer(2,"clarification",text,null,null,null,null,null);
    }
    Answer clarification(List<ClarificationField> fields) {
        String labels=fields.stream().map(field -> switch(field) {
            case TARGET -> "대상";
            case PERIOD -> "조회 기간";
            case CONDITION -> "조회 조건";
        }).collect(java.util.stream.Collectors.joining(", "));
        return new Answer(2,"clarification","확인할 "+labels+"을 알려 주세요.",null,null,null,null,null);
    }
    Answer render(Document document,Template template,List<ResolvedPlan> preparedPlans) {
        if (document.evidence().isEmpty()) {
            if (!document.notices().isEmpty()) {
                String text=document.notices().stream().map(this::noticeText).collect(java.util.stream.Collectors.joining("\n"));
                String code=document.notices().stream().allMatch(notice -> notice.resolution()==Resolution.LIMITED || notice.resolution()==Resolution.EXHAUSTED) ? "limited" : "clarification";
                var choices=choiceViews(document.notices());
                return new Answer(2,code,text,null,null,null,null,choices.isEmpty()?null:choices);
            }
            String text=switch(template) {
                case CLARIFICATION -> "대상이나 조건을 더 알려 주세요.";
                case UNSUPPORTED -> "이 요청은 현재 지원하지 않습니다.";
                case LIMITED -> "현재 권한으로 요청한 범위를 조회할 수 없습니다.";
                case UNAVAILABLE -> "현재 데이터를 조회하지 못했습니다. 다시 요청해 주세요.";
                case REVIEW_DELETE_NEEDS_SELECTION -> "삭제할 리뷰를 확정할 수 없습니다. 리뷰 제목이나 대상을 확인해 주세요. 삭제된 리뷰는 없습니다.";
                case DRAFT_CANCELLED -> "공지 초안을 취소했습니다. 공지는 게시되지 않았습니다.";
                case EVIDENCE -> throw invalid();
            };
            return new Answer(2,template.name().toLowerCase(java.util.Locale.ROOT),text,null,null,null,null,null);
        }
        String text=document.evidence().stream().map(item -> formatEvidence.apply(item.result()))
                .collect(java.util.stream.Collectors.joining("\n"));
        var completedPlans=document.evidence().stream().map(Evidence::planId).collect(java.util.stream.Collectors.toSet());
        var missingPlans=preparedPlans.stream().filter(plan -> !completedPlans.contains(plan.id())).toList();
        if (!missingPlans.isEmpty()) {
            text+="\n조회하지 못한 항목: "+missingPlans.stream().map(plan -> metricLabel(plan.query())).collect(java.util.stream.Collectors.joining(", "))+".";
        }
        if (!document.notices().isEmpty()) text+="\n"+document.notices().stream().map(this::noticeText).collect(java.util.stream.Collectors.joining("\n"));
        if (template==Template.UNAVAILABLE) text+="\n조회하지 못한 항목이 있습니다. 해당 값은 확인하지 못했습니다.";
        if (template==Template.EVIDENCE && document.taskId()!=null && document.evidence().size()==1
                && missingPlans.isEmpty() && document.notices().isEmpty()
                && document.evidence().getFirst().result().query() instanceof SemanticQuery.SchedulePreview) {
            text+="\n등록하려면 10분 안에 이 대화에 다음 확인 명령을 입력해 주세요.\n"
                    +Action.SCHEDULE.message(document.taskId());
        }
        if (template==Template.EVIDENCE && document.taskId()!=null && document.evidence().size()==1
                && missingPlans.isEmpty() && document.notices().isEmpty()
                && document.evidence().getFirst().result().values() instanceof ClassCancellationNoticeEvidence preview
                && preview.outcome()==ClassCancellationNoticeOutcome.READY && preview.target()!=null) {
            text+="\n게시하려면 10분 안에 같은 대화에 다음 확인 명령을 입력해 주세요.\n"
                    +Action.PUBLISH_ANNOUNCEMENT.message(java.util.UUID.fromString(
                            document.evidence().getFirst().evidenceId()));
        }
        if (template==Template.EVIDENCE && document.taskId()!=null && document.evidence().size()==1
                && missingPlans.isEmpty() && document.notices().isEmpty()
                && document.evidence().getFirst().result().values() instanceof ClassEnrollmentEvidence preview
                && preview.outcome()==ClassEnrollmentOutcome.READY && preview.target()!=null) {
            text+="\n승인하려면 10분 안에 이 대화에 다음 확인 명령을 입력해 주세요.\n"
                    +Action.ENROLL_STUDENT.message(java.util.UUID.fromString(
                            document.evidence().getFirst().evidenceId()));
        }
        if (template==Template.EVIDENCE && document.taskId()!=null && document.evidence().size()==1
                && missingPlans.isEmpty() && document.notices().isEmpty()
                && document.evidence().getFirst().result().values() instanceof StaffTerminationEvidence preview
                && preview.outcome()==StaffTerminationOutcome.READY && preview.target()!=null) {
            text+="\n승인하려면 10분 안에 이 대화에 다음 확인 명령을 입력해 주세요.\n"
                    +Action.TERMINATE_STAFF.message(java.util.UUID.fromString(
                            document.evidence().getFirst().evidenceId()));
        }
        if (template == Template.EVIDENCE && document.evidence().size() == 1
                && missingPlans.isEmpty() && document.notices().isEmpty()
                && document.evidence().getFirst().result().values() instanceof ReportGenerationPreviewEvidence preview
                && preview.outcome() == ReportPreviewOutcome.READY && preview.target() != null) {
            text += "\n승인하려면 10분 안에 같은 대화에 다음 확인 명령을 입력해 주세요.\n"
                    + Action.GENERATE_REPORT.message(document.evidence().getFirst().planId());
        }
        Instant asOf=document.evidence().stream().map(item -> item.result().asOf()).min(Instant::compareTo).orElseThrow();
        text+="\n조회 기준: "+DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'KST'").withZone(ZoneId.of("Asia/Seoul")).format(asOf);
        Long count=document.evidence().size()==1 && document.evidence().getFirst().result().values() instanceof Count value ? value.count() : null;
        List<StudentRow> items=document.evidence().size()==1 && document.evidence().getFirst().result().values() instanceof Students rows ? rows.students() : null;
        var choices=choiceViews(document.notices());
        var visuals = document.evidence().stream().map(Evidence::result)
                .flatMap(result -> ChatbotVisualComposer.compose(result, metricLabel(result.query())).stream()).toList();
        return new Answer(2,"facts",text,document.evidence().size()==1 ? document.evidence().getFirst().result().population() : "multiple_read_facts",
                asOf,count,items,choices.isEmpty()?null:choices,visuals);
    }
    private String metricLabel(SemanticQuery query) {
        return switch(query) {
            case SemanticQuery.AnnouncementAudience ignored -> "공지 공개 범위";
            case SemanticQuery.AnnouncementReaderCount ignored -> "공지 열람 학생 수";
            case SemanticQuery.QnaAnswerStatus ignored -> "질문 답변 상태";
            case SemanticQuery.QnaSummary ignored -> "질문과 답변";
            case SemanticQuery.QnaUnanswered ignored -> "미답변 질문";
            case SemanticQuery.QnaCategory ignored -> "질문 분류";
            case SemanticQuery.RecentReviews ignored -> "최근 리뷰";
            case SemanticQuery.ReviewAcademyScope ignored -> "학원별 리뷰 기능 범위";
            case SemanticQuery.ReviewPopup ignored -> "리뷰 팝업 설정";
            case SemanticQuery.ReviewAverageRating ignored -> "리뷰 평점";
            case SemanticQuery.ReviewDeleteGuard ignored -> "리뷰 삭제 범위";
            case SemanticQuery.AnnouncementDraft ignored -> "공지 초안";
            case SemanticQuery.ActiveCount ignored -> "활성 학생 수";
            case SemanticQuery.AssignmentAtomicRead ignored -> "과제 제출 정보";
            case SemanticQuery.CurrentAccountDetails ignored -> "내 계정 정보";
            case SemanticQuery.CurrentTenantIdentity ignored -> "현재 학원";
            case SemanticQuery.WeeklyAnalysisRequirements ignored -> "성적 분석 예약 범위";
            case SemanticQuery.SummaryScopeRequirements ignored -> "성적·제출률 조회 범위";
            case SemanticQuery.SchedulePolicy ignored -> "예약 안내";
            case SemanticQuery.ScheduleInputDraft ignored -> "주간 알림 입력";
            case SemanticQuery.SchedulePreview ignored -> "예약 미리보기";
            case SemanticQuery.CurrentTenantBranding ignored -> "학원 표시 이름과 로고";
            case SemanticQuery.TenantDeletionGuard ignored -> "학원 삭제 권한과 범위";
            case SemanticQuery.TenantRenameGuard ignored -> "학원 이름 변경 권한";
            case SemanticQuery.StaffOnLeave ignored -> "휴직 직원 명단";
            case SemanticQuery.StaffActivation ignored -> "직원 활성 여부";
            case SemanticQuery.StaffTerminationPreview ignored -> "직원 퇴사 확인";
            case SemanticQuery.ActiveStaffCount ignored -> "활성 직원 수";
            case SemanticQuery.ActiveList ignored -> "활성 학생 명단";
            case SemanticQuery.UnenrolledActiveStudents ignored -> "현재 미수강 활성 학생 명단";
            case SemanticQuery.WithdrawalsThisMonth ignored -> "이번 달 퇴원 이력";
            case SemanticQuery.InstructorClasses ignored -> "담당 수업";
            case SemanticQuery.ClassCancellationNoticePreview ignored -> "반 휴강 공지 미리보기";
            case SemanticQuery.QuestionAuthorCheck ignored -> "질문 작성자 기록";
            case SemanticQuery.ClassAnnouncementsLastWeek ignored -> "지난주 반 공지";
            case SemanticQuery.AnnouncementTargetNames ignored -> "공지 공개 대상";
            case SemanticQuery.AnnouncementGroups ignored -> "전체 공지와 반 대상 공지";
            case SemanticQuery.ClassRemovalAnnouncementImpact ignored -> "반 삭제 시 공지 공개 범위";
            case SemanticQuery.ClassEnrollmentPreview ignored -> "수강 등록 확인";
            case SemanticQuery.StudentClasses ignored -> "현재 수강 중인 수업";
            case SemanticQuery.ClassInstructor ignored -> "현재 담당 강사";
            case SemanticQuery.ClassMembers members -> members.countOnly() ? "반 수강생 수" : "반 수강 명단";
            case SemanticQuery.DistinctStudents ignored -> "반 고유 학생 수";
            case SemanticQuery.FindStudent ignored -> "학생 조회";
            case SemanticQuery.StudentScores ignored -> "학생 성적";
            case SemanticQuery.FindExam ignored -> "시험 조회";
            case SemanticQuery.RelativeClassGradeProjection ignored -> "반별 상대등급 조회";
            case SemanticQuery.AssignmentScoreComparison ignored -> "과제와 연결 시험의 공식 점수";
            case SemanticQuery.AssignmentUnsubmittedHistory ignored -> "과거 과제 미제출 명단";
            case SemanticQuery.AssignmentRecipientEligibility ignored -> "과제 대상 여부";
            case SemanticQuery.AssignmentRecipientHistory ignored -> "과제 대상 이력";
            case SemanticQuery.AssignmentUnsubmitted ignored -> "과제 미제출 학생";
            case SemanticQuery.AssignmentSubmissionRate ignored -> "과제 제출률";
            case SemanticQuery.ExamAndQnaOverview ignored -> "시험 평균과 미답변 질문 수";
            case SemanticQuery.ExamPassRateCoverage ignored -> "시험 합격률과 미제출 범위";
            case SemanticQuery.ExamRegistrationCheck ignored -> "응시자 등록 여부 확인";
            case SemanticQuery.PurposeExam ignored -> "시험 용도 확인";
            case SemanticQuery.ExamGradeProjection ignored -> "시험 등급";
            case SemanticQuery.ExamPassStatus ignored -> "합격 상태";
            case SemanticQuery.OmrJobStatus ignored -> "OMR 채점 상태";
            case SemanticQuery.OmrIdentityLinkPolicy ignored -> "OMR 학생 연결 정책";
            case SemanticQuery.OmrDuplicatePolicy ignored -> "OMR 중복 업로드";
            case SemanticQuery.ReportGenerationPreview ignored -> "성적표 생성 미리보기";
            case SemanticQuery.ReportDownload ignored -> "성적표 다운로드";
            case SemanticQuery.ExamStatistics ignored -> "시험 통계";
            case SemanticQuery.FindAssignment ignored -> "과제 조회";
            case SemanticQuery.SubmissionStatistics assignment -> Boolean.TRUE.equals(assignment.includeUnsubmitted())?"미제출자":"제출률";
        };
    }
    private static AiException invalid() { return new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID); }
}
