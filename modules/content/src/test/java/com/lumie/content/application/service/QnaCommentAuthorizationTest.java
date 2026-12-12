package com.lumie.content.application.service;

import com.lumie.common.auth.Role;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.content.application.dto.request.CreateCommentRequest;
import com.lumie.content.application.dto.request.CreateQnaRequest;
import com.lumie.content.domain.entity.QnaBoard;
import com.lumie.content.domain.entity.QnaComment;
import com.lumie.content.application.port.out.QnaBoardPersistencePort;
import com.lumie.content.application.port.out.QnaCommentPersistencePort;
import com.lumie.file.api.FileService;
import com.lumie.file.api.PreparedUploadSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class QnaCommentAuthorizationTest {

    private final QnaBoardPersistencePort boards = mock(QnaBoardPersistencePort.class);
    private final QnaCommentPersistencePort comments = mock(QnaCommentPersistencePort.class);
    private final FileService files = mock(FileService.class);
    private final QnaCommandService service = new QnaCommandService(boards, comments, files);

    @AfterEach
    void clearUserContext() {
        UserContextHolder.clear();
    }

    @Test
    void studentCannotPostOrDeleteComments() {
        UserContextHolder.setUserId(10L);
        UserContextHolder.setUserRole(Role.STUDENT);

        assertThatThrownBy(() -> service.addComment(1L, new CreateCommentRequest("답변")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.deleteComment(1L, 2L))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(boards, comments);
    }

    @Test
    void studentCannotDeleteQnaThroughEitherDeleteEntryPoint() {
        UserContextHolder.setUserId(10L);
        UserContextHolder.setUserRole(Role.STUDENT);

        assertThatThrownBy(() -> service.deleteMyQna(1L))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.deleteQna(1L))
                .isInstanceOf(BusinessException.class);

        verifyNoInteractions(boards, comments, files);
    }

    @Test
    void staffCanDeleteQnaThroughEitherDeleteEntryPoint() {
        UserContextHolder.setUserId(42L);
        UserContextHolder.setUserRole(Role.INSTRUCTOR);
        QnaBoard personalBoard = board();
        QnaBoard staffBoard = board();
        given(boards.findById(1L)).willReturn(Optional.of(personalBoard), Optional.of(staffBoard));

        service.deleteMyQna(1L);
        service.deleteQna(1L);

        verify(boards).delete(personalBoard);
        verify(boards).delete(staffBoard);
        verify(files, org.mockito.Mockito.times(2)).deleteFilesByEntity("qna", 1L);
    }

    @Test
    void qnaCreationAttachesVerifiedUploadSessions() {
        UserContextHolder.setUserId(10L);
        UserContextHolder.setUserRole(Role.STUDENT);
        UUID sessionId = UUID.randomUUID();
        PreparedUploadSession prepared = new PreparedUploadSession(
                sessionId, "question.pdf", "application/pdf", 10L, "demo/qna/question.pdf", "etag");
        given(files.prepareUploadSessions("qna", List.of(sessionId))).willReturn(List.of(prepared));
        given(boards.save(any(QnaBoard.class))).willAnswer(invocation -> {
            QnaBoard board = invocation.getArgument(0);
            ReflectionTestUtils.setField(board, "id", 1L);
            return board;
        });

        service.createQna(new CreateQnaRequest(null, "질문", "내용", null, List.of(sessionId)));

        verify(files).attachUploadSessions("qna", 1L, List.of(prepared));
    }

    @Test
    void staffReplyUsesAuthenticatedUserIdAndMarksQuestionAnswered() {
        UserContextHolder.setUserId(42L);
        UserContextHolder.setUserRole(Role.INSTRUCTOR);
        QnaBoard board = board();
        given(boards.findByIdWithComments(1L)).willReturn(Optional.of(board));
        given(comments.save(any(QnaComment.class))).willAnswer(invocation -> invocation.getArgument(0));

        var response = service.addComment(1L, new CreateCommentRequest("답변"));

        assertThat(response.userId()).isEqualTo(42L);
        assertThat(response.commentContent()).isEqualTo("답변");
        assertThat(board.getIsAnswered()).isTrue();
    }

    @Test
    void deletingAnotherReplyKeepsAnsweredWhenDeletedStaffReplyRemains() {
        UserContextHolder.setUserId(42L);
        UserContextHolder.setUserRole(Role.MANAGER);
        QnaBoard board = board();
        QnaComment deletedStaffReply = QnaComment.createByStaff(board, 20L, "이전 답변");
        ReflectionTestUtils.setField(deletedStaffReply, "id", 2L);
        ReflectionTestUtils.setField(deletedStaffReply, "userId", null);
        QnaComment otherReply = QnaComment.createByStaff(board, 42L, "새 답변");
        ReflectionTestUtils.setField(otherReply, "id", 3L);
        board.addComment(deletedStaffReply);
        board.addComment(otherReply);
        given(boards.findByIdWithComments(1L)).willReturn(Optional.of(board));

        service.deleteComment(1L, 3L);

        assertThat(board.getComments()).containsExactly(deletedStaffReply);
        assertThat(board.getIsAnswered()).isTrue();
    }

    @Test
    void legacyStudentCommentDoesNotCountAsStaffAnswer() {
        UserContextHolder.setUserId(42L);
        UserContextHolder.setUserRole(Role.INSTRUCTOR);
        QnaBoard board = board();
        QnaComment legacyStudentComment = QnaComment.createByStaff(board, 20L, "옛 학생 댓글");
        ReflectionTestUtils.setField(legacyStudentComment, "id", 2L);
        ReflectionTestUtils.setField(legacyStudentComment, "userId", null);
        ReflectionTestUtils.setField(legacyStudentComment, "studentId", 30L);
        board.addComment(legacyStudentComment);
        assertThat(board.getIsAnswered()).isFalse();

        QnaComment staffReply = QnaComment.createByStaff(board, 42L, "교사 답변");
        ReflectionTestUtils.setField(staffReply, "id", 3L);
        board.addComment(staffReply);
        assertThat(board.getIsAnswered()).isTrue();
        given(boards.findByIdWithComments(1L)).willReturn(Optional.of(board));

        service.deleteComment(1L, 3L);

        assertThat(board.getComments()).containsExactly(legacyStudentComment);
        assertThat(board.getIsAnswered()).isFalse();
    }

    private static QnaBoard board() {
        QnaBoard board = QnaBoard.create(10L, "질문", "내용");
        ReflectionTestUtils.setField(board, "id", 1L);
        return board;
    }
}
