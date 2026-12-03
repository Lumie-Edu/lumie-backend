package com.lumie.student.adapter.in.internal;

import com.lumie.common.adapter.paging.SpringPaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.lumie.student.api.StudentService.ActiveStudentIdentity;
import com.lumie.student.application.port.out.StudentPersistencePort;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

class ChatbotStudentLookupTest {
    private final StudentPersistencePort students = mock(StudentPersistencePort.class);
    private final StudentServiceAdapter adapter = new StudentServiceAdapter(students);

    @Test void accountIdsAndStudentPermissionsRemainSeparate() {
        var page = SpringPaging.from(PageRequest.of(0, 21));
        var linked = new ActiveStudentIdentity(11L, 1011L);
        when(students.findActiveChatbotIdentitiesByAccountIds(List.of(1011L, 1012L), List.of(11L), page))
                .thenReturn(List.of(linked));

        assertThat(adapter.findActiveChatbotIdentitiesByAccountIds(List.of(1011L, 1012L), List.of(11L), 21))
                .containsExactly(linked);
        verify(students).findActiveChatbotIdentitiesByAccountIds(List.of(1011L, 1012L), List.of(11L), page);
    }

    @Test void emptyPermissionDoesNotSearchOtherStudents() {
        assertThat(adapter.findActiveChatbotIdentitiesByAccountIds(List.of(1011L), List.of(), 21)).isEmpty();
        verifyNoInteractions(students);
    }
}
