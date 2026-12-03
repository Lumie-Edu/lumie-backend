package com.lumie.content.application.service;

import com.lumie.common.auth.AuthorizationGuard;
import com.lumie.common.auth.Role;
import com.lumie.common.exception.CommonErrorCode;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.content.application.dto.response.QnaBoardResponse;
import com.lumie.content.application.dto.response.QnaDetailResponse;
import com.lumie.content.application.dto.response.QnaUnansweredOverdueResponse;
import com.lumie.content.domain.entity.QnaBoard;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import com.lumie.common.exception.BusinessException;
import com.lumie.content.domain.exception.ContentErrorCode;
import com.lumie.content.application.port.out.QnaBoardPersistencePort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(readOnly = true)
public class QnaQueryService {

    private static final String DELETED_STUDENT_NAME = "삭제된 학생";
    private static final String DELETED_STAFF_NAME = "삭제된 선생님";

    private final QnaBoardPersistencePort qnaBoardRepository;
    private final StudentService studentService;
    private final StaffService staffService;

    public PageResult<QnaBoardResponse> listQnas(String keyword, Boolean isAnswered, PageQuery pageable) {
        AuthorizationGuard.requireStaff();
        log.debug("Listing Q&As with pagination, keyword={}, isAnswered={}", keyword, isAnswered);

        List<Long> userIds = null;
        if (keyword != null && !keyword.isBlank()) {
            String tenantSlug = TenantContextHolder.getRequiredTenant();
            userIds = studentService.searchUserIds(tenantSlug, keyword);
        }

        PageResult<QnaBoard> page = qnaBoardRepository.search(keyword, userIds, isAnswered, pageable);

        return enrichWithUserNames(page);
    }

    public PageResult<QnaBoardResponse> listQnasByUser(Long qnaUserId, PageQuery pageable) {
        AuthorizationGuard.requireStaff();
        log.debug("Listing Q&As for user: {}", qnaUserId);

        PageResult<QnaBoard> page = qnaBoardRepository.findByQnaUserId(qnaUserId, pageable);
        return enrichWithUserNames(page);
    }

    public PageResult<QnaBoardResponse> listMyQnas(String keyword, Boolean isAnswered, PageQuery pageable) {
        requireCurrentStudent();
        PageResult<QnaBoard> page = qnaBoardRepository.searchByUser(
                UserContextHolder.getRequiredUserId(), keyword, isAnswered, pageable);
        return enrichWithUserNames(page);
    }

    public PageResult<QnaBoardResponse> listUnansweredQnas(PageQuery pageable) {
        AuthorizationGuard.requireStaff();
        log.debug("Listing unanswered Q&As");

        PageResult<QnaBoard> page = qnaBoardRepository.findByIsAnsweredFalse(pageable);
        return enrichWithUserNames(page);
    }

    @Transactional
    public QnaDetailResponse getQna(Long id) {
        log.debug("Getting Q&A detail: {}", id);

        QnaBoard qnaBoard = qnaBoardRepository.findByIdWithComments(id)
                .orElseThrow(() -> new BusinessException(ContentErrorCode.QNA_NOT_FOUND));

        requireStudentOwnerOrStaff(qnaBoard);
        return toDetail(qnaBoard);
    }

    @Transactional
    public QnaDetailResponse getMyQna(Long id) {
        requireCurrentStudent();
        QnaBoard qnaBoard = qnaBoardRepository.findByIdWithComments(id)
                .orElseThrow(() -> new BusinessException(ContentErrorCode.QNA_NOT_FOUND));
        requireCurrentStudentOwns(qnaBoard);
        return toDetail(qnaBoard);
    }

    private QnaDetailResponse toDetail(QnaBoard qnaBoard) {
        Long currentUserId = com.lumie.common.tenant.UserContextHolder.getUserId();
        if (currentUserId != null && currentUserId.equals(qnaBoard.getQnaUserId())) {
            qnaBoard.markAsReadByAuthor();
        }

        String tenantSlug = TenantContextHolder.getRequiredTenant();
        String userName = qnaBoard.getQnaUserId() == null
                ? DELETED_STUDENT_NAME
                : studentService.getStudentsByUserIds(tenantSlug, List.of(qnaBoard.getQnaUserId()))
                        .students()
                        .stream()
                        .findFirst()
                        .map(StudentService.StudentData::studentName)
                        .orElse(DELETED_STUDENT_NAME);

        List<Long> userIds = qnaBoard.getComments().stream()
                .map(c -> c.getUserId())
                .filter(userId -> userId != null)
                .distinct()
                .collect(Collectors.toList());

        Map<Long, String> staffNameMap = userIds.stream()
                .flatMap(userId -> staffService.getStaffByUserId(tenantSlug, userId)
                        .map(s -> Map.entry(userId, s.name()))
                        .stream())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a));

        return QnaDetailResponse.from(qnaBoard, userName, staffNameMap, DELETED_STAFF_NAME);
    }

    public QnaUnansweredOverdueResponse getUnansweredOverdueStatistics(long thresholdHours) {
        AuthorizationGuard.requireStaff();
        log.debug("Computing unanswered Q&A count, thresholdHours={}", thresholdHours);
        Instant threshold = Instant.now().minusSeconds(thresholdHours * 3600L);
        long count = qnaBoardRepository.countByIsAnsweredFalseAndCreatedAtBefore(threshold);
        return new QnaUnansweredOverdueResponse(count, thresholdHours);
    }

    public boolean canUserViewQna(Long qnaId, String role, Long userId) {
        if (role == null) {
            return false;
        }
        return qnaBoardRepository.findById(qnaId)
                .map(qna -> Role.valueOf(role) != Role.STUDENT
                        || (qna.getQnaUserId() != null && qna.getQnaUserId().equals(userId)))
                .orElse(false);
    }

    private void requireStudentOwnerOrStaff(QnaBoard qna) {
        Role role = UserContextHolder.getUserRole();
        if (role != Role.STUDENT) {
            AuthorizationGuard.requireStaff();
            return;
        }
        requireCurrentStudentOwns(qna);
    }

    private void requireCurrentStudent() {
        if (UserContextHolder.getUserRole() != Role.STUDENT) {
            throw new BusinessException(CommonErrorCode.FORBIDDEN);
        }
        UserContextHolder.getRequiredUserId();
    }

    private void requireCurrentStudentOwns(QnaBoard qna) {
        Long userId = UserContextHolder.getRequiredUserId();
        if (!userId.equals(qna.getQnaUserId())) {
            throw new BusinessException(CommonErrorCode.FORBIDDEN);
        }
    }

    private PageResult<QnaBoardResponse> enrichWithUserNames(PageResult<QnaBoard> page) {
        Map<Long, Integer> commentCounts = page.items().isEmpty() ? Map.of() : qnaBoardRepository
                .countCommentsByBoardIds(page.items().stream().map(QnaBoard::getId).toList());
        List<Long> userIds = page.items().stream()
                .map(QnaBoard::getQnaUserId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());

        if (userIds.isEmpty()) {
            return page.map(qna -> QnaBoardResponse.from(qna, DELETED_STUDENT_NAME, commentCounts.getOrDefault(qna.getId(), 0)));
        }

        String tenantSlug = TenantContextHolder.getRequiredTenant();
        var students = studentService.getStudentsByUserIds(tenantSlug, userIds).students();

        Map<Long, String> nameMap = students.stream()
                .collect(Collectors.toMap(
                        StudentService.StudentData::userId,
                        StudentService.StudentData::studentName,
                        (a, b) -> a
                ));

        return page.map(qna -> QnaBoardResponse.from(
                qna,
                nameMap.getOrDefault(qna.getQnaUserId(), DELETED_STUDENT_NAME),
                commentCounts.getOrDefault(qna.getId(), 0)
        ));
    }
}
