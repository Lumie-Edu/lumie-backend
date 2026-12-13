package com.lumie.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import java.util.HashSet;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.test.annotation.DirtiesContext.HierarchyMode;
import org.springframework.test.context.TestContext;

class TestContextShutdownTest {
    @Test
    void sharedContextRemainsAvailableBetweenClassesAndClosesAtSessionEnd() throws Exception {
        var closed = new AtomicInteger();
        var application = new GenericApplicationContext();
        application.registerBean("resource", AutoCloseable.class, () -> () -> closed.incrementAndGet(),
                definition -> definition.setDestroyMethodName("close"));
        application.refresh();
        var listener = new TestContextShutdown(new HashSet<>());
        TestContext first = testContext(application);
        TestContext second = testContext(application);
        try {
            listener.afterTestClass(first);
            listener.afterTestClass(second);
            assertThat(application.isActive()).isTrue();
            assertThat(closed).hasValue(0);
            listener.launcherSessionClosed(null);
            assertThat(application.isActive()).isFalse();
            assertThat(closed).hasValue(1);
            listener.launcherSessionClosed(null);
            assertThat(closed).hasValue(1);
        } finally {
            application.close();
        }
    }

    private TestContext testContext(GenericApplicationContext application) {
        TestContext context = mock(TestContext.class);
        when(context.hasApplicationContext()).thenAnswer(invocation -> application.isActive());
        doAnswer(invocation -> { application.close(); return null; })
                .when(context).markApplicationContextDirty(HierarchyMode.EXHAUSTIVE);
        return context;
    }

    @Test
    void missingContextIsNotLoadedDuringCleanup() throws Exception {
        var listener = new TestContextShutdown(new HashSet<>());
        TestContext context = mock(TestContext.class);
        listener.afterTestClass(context);
        listener.launcherSessionClosed(null);
        verify(context, never()).getApplicationContext();
        verify(context, never()).markApplicationContextDirty(any());
    }

    @Test
    void nestedSuitesDoNotCloseTheOuterSessionContext() throws Exception {
        var application = new GenericApplicationContext();
        application.refresh();
        var listener = new TestContextShutdown(new HashSet<>());
        try {
            listener.launcherSessionOpened(null);
            listener.launcherSessionOpened(null);
            listener.afterTestClass(testContext(application));
            listener.launcherSessionClosed(null);
            assertThat(application.isActive()).isTrue();
            listener.launcherSessionClosed(null);
            assertThat(application.isActive()).isFalse();
        } finally {
            application.close();
        }
    }

    @Test
    void cleanupIsRegisteredWithSpringAndTheLauncherSession() {
        assertThat(org.springframework.core.io.support.SpringFactoriesLoader.loadFactoryNames(
                org.springframework.test.context.TestExecutionListener.class, getClass().getClassLoader()))
                .contains(TestContextShutdown.class.getName());
        assertThat(java.util.ServiceLoader.load(org.junit.platform.launcher.LauncherSessionListener.class).stream()
                .anyMatch(provider -> provider.type() == TestContextShutdown.class)).isTrue();
    }
}
