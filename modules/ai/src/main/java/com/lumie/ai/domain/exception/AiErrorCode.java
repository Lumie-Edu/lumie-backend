package com.lumie.ai.domain.exception;

import com.lumie.common.exception.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AiErrorCode implements ErrorCode {

    CONVERSATION_NOT_FOUND("AI_001", "대화를 찾을 수 없습니다.", 404),
    MESSAGE_NOT_FOUND("AI_002", "메시지를 찾을 수 없습니다.", 404),
    SCHEDULED_TASK_NOT_FOUND("AI_003", "예약 작업을 찾을 수 없습니다.", 404),
    INVALID_SQL("AI_004", "요청한 작업을 처리할 수 없습니다.", 400),
    GEMINI_API_ERROR("AI_005", "AI 요청을 처리하지 못했습니다.", 502),
    PENDING_ACTION_NOT_FOUND("AI_006", "대기 중인 작업을 찾을 수 없습니다.", 404),
    TOOL_EXECUTION_ERROR("AI_007", "요청한 기능을 실행하지 못했습니다.", 500),
    INTERNAL_SERVICE_ERROR("AI_008", "요청을 처리하지 못했습니다.", 502),
    INVALID_TOOL("AI_009", "지원하지 않는 기능입니다.", 400),
    CONVERSATION_STATE_CONFLICT("AI_010", "대화 상태가 변경되었습니다. 현재 상태에서 다시 요청해 주세요.", 409),
    SEMANTIC_REQUEST_INVALID("AI_011", "조회 요청이 검증된 계획과 일치하지 않습니다.", 400),
    SEMANTIC_ACCESS_DENIED("AI_012", "현재 권한으로 이 요청을 처리할 수 없습니다.", 403),
    STALE_ASSISTANT_ATTEMPT("AI_013", "현재 처리 중인 요청이 아닙니다.", 409),
    SEMANTIC_RESULT_MISMATCH("AI_014", "조회 결과의 기준을 확인하지 못했습니다.", 502),
    CHATBOT_REQUEST_INVALID("AI_015", "챗봇 요청의 입력을 확인해 주세요.", 400),
    CHATBOT_REQUEST_LIMIT("AI_016", "챗봇 요청 한도에 도달했습니다. 잠시 후 다시 요청해 주세요.", 429);

    private final String code;
    private final String message;
    private final int status;
}
