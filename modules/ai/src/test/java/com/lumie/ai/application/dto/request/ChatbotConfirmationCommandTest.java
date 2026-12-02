package com.lumie.ai.application.dto.request;

import com.lumie.ai.application.dto.request.ChatbotConfirmationCommand.Action;
import com.lumie.ai.domain.exception.AiException;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatbotConfirmationCommandTest {

    @ParameterizedTest
    @EnumSource(Action.class)
    void requiresTheExactCommandAndACompletePreviewId(Action action) {
        var id = UUID.randomUUID();
        String command = action.message(id);
        assertThat(ChatbotConfirmationCommand.parse(command)).contains(new ChatbotConfirmationCommand(action, id));
        assertThat(ChatbotConfirmationCommand.parse("승인")).isEmpty();
        assertThat(ChatbotConfirmationCommand.parse(null)).isEmpty();
        assertThatThrownBy(() -> ChatbotConfirmationCommand.parse(action.message(id).replace(id.toString(), "1-1-1-1-1")))
                .isInstanceOf(AiException.class);
        assertThat(ChatbotConfirmationCommand.parse("이전 답변: " + command)).isEmpty();
        assertThatThrownBy(() -> ChatbotConfirmationCommand.parse(command + " 부탁해"))
                .isInstanceOf(AiException.class);
        assertThatThrownBy(() -> ChatbotConfirmationCommand.parse(command.substring(0, command.indexOf(' '))))
                .isInstanceOf(AiException.class);
    }
}
