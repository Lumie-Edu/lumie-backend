package com.lumie.exam.adapter.in.event;

import com.lumie.exam.application.service.OmrSubmissionService;
import com.lumie.student.api.StudentRegisteredEvent;
import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

class StudentRegisteredListenerTransactionBoundaryTest {

    @Test
    void listenerDoesNotHoldATransactionAroundItsTransactionalWorkAndCompletion() throws Exception {
        Method listenerMethod = StudentRegisteredListener.class
                .getMethod("onStudentRegistered", StudentRegisteredEvent.class);
        ApplicationModuleListener listener = listenerMethod.getAnnotation(ApplicationModuleListener.class);
        Method backfillMethod = OmrSubmissionService.class
                .getMethod("linkSingleUnmatchedByPhone", String.class, Long.class);
        Transactional backfillTransaction = backfillMethod.getAnnotation(Transactional.class);

        assertThat(listener).isNotNull();
        assertThat(listener.propagation()).isEqualTo(Propagation.NOT_SUPPORTED);
        assertThat(backfillTransaction).isNotNull();
        assertThat(backfillTransaction.propagation()).isEqualTo(Propagation.REQUIRED);
    }
}
