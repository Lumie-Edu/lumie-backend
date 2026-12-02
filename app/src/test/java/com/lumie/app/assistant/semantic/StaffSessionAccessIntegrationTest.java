package com.lumie.app.assistant.semantic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.lumie.auth.adapter.out.config.SessionConfig;
import com.lumie.auth.application.dto.request.LoginRequest;
import com.lumie.auth.application.exception.AuthErrors.UserDisabledException;
import com.lumie.auth.application.service.AuthSessionService;
import com.lumie.auth.domain.vo.DeviceCategory;
import com.lumie.auth.domain.vo.SessionMetadata;
import com.lumie.common.auth.Role;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.staff.api.StaffService;
import com.lumie.staff.api.StaffTerminationService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@Tag("integration")
class StaffSessionAccessIntegrationTest extends SemanticApiTestBase {
    private static final String LOCAL = "semantic-a";
    private static final String FOREIGN = "semantic-b";
    private static final long OWNER_ID = 910101L;
    private static final long INSTRUCTOR_ID = 910103L;

    private final MockMvc mvc;
    private final AuthSessionService auth;
    private final SessionConfig sessions;
    private final StaffService staff;
    private final StaffTerminationService termination;

    @Autowired
    StaffSessionAccessIntegrationTest(MockMvc mvc, AuthSessionService auth, SessionConfig sessions,
                                      StaffService staff, StaffTerminationService termination) {
        this.mvc = mvc;
        this.auth = auth;
        this.sessions = sessions;
        this.staff = staff;
        this.termination = termination;
    }

    @Test
    void confirmedTerminationInvalidatesEverySessionAndReactivationDoesNotRestoreOldCookies() throws Exception {
        long localId = SemanticFixtureDatabase.TENANT_A;
        var owner = login(OWNER_ID, LOCAL, localId, DeviceCategory.PC);
        var instructor = login(INSTRUCTOR_ID, LOCAL, localId, DeviceCategory.PC);
        var otherDevice = login(INSTRUCTOR_ID, LOCAL, localId, DeviceCategory.UNKNOWN);
        var foreign = login(910201L, FOREIGN, SemanticFixtureDatabase.TENANT_B, DeviceCategory.PC);
        mvc.perform(withSession(get("/v1/me"), instructor, LOCAL)).andExpect(status().isOk());

        var candidate = TenantContextHolder.withinContext(LOCAL, localId,
                () -> staff.findTerminationCandidate(INSTRUCTOR_ID).orElseThrow());
        UserContextHolder.setUserId(OWNER_ID);
        UserContextHolder.setUserRole(Role.OWNER);
        try {
            assertThat(TenantContextHolder.withinContext(LOCAL, localId,
                    () -> termination.terminateConfirmed(candidate.staffId(), INSTRUCTOR_ID, candidate.version())))
                    .isTrue();
        } finally {
            UserContextHolder.clear();
        }

        try {
            mvc.perform(withSession(get("/v1/me"), instructor, LOCAL)).andExpect(status().isUnauthorized());
            assertThatThrownBy(() -> login(INSTRUCTOR_ID, LOCAL, localId, DeviceCategory.PC))
                    .isInstanceOf(UserDisabledException.class);
            mvc.perform(withSession(get("/v1/me"), owner, LOCAL)).andExpect(status().isOk());
            mvc.perform(withSession(get("/v1/me"), foreign, FOREIGN)).andExpect(status().isOk());
        } finally {
            mvc.perform(withSession(post("/v1/staff/{id}/reactivate", candidate.staffId()), owner, LOCAL))
                    .andExpect(status().isNoContent());
        }

        mvc.perform(withSession(get("/v1/me"), otherDevice, LOCAL)).andExpect(status().isUnauthorized());
        var newSession = login(INSTRUCTOR_ID, LOCAL, localId, DeviceCategory.PC);
        mvc.perform(withSession(get("/v1/me"), newSession, LOCAL)).andExpect(status().isOk());
    }

    private Cookie login(long userId, String slug, long tenantId, DeviceCategory device) {
        var login = TenantContextHolder.withinContext(slug, tenantId,
                () -> auth.login(new LoginRequest("semantic_" + userId, "semantic-fixture-only"),
                        new SessionMetadata("staff-session-fixture", device)));
        return new Cookie(sessions.getCookieName(), login.sessionId());
    }

    private static MockHttpServletRequestBuilder withSession(MockHttpServletRequestBuilder request, Cookie session,
                                                            String slug) {
        return request.cookie(session).header("Origin", "http://localhost").header("X-Tenant-Slug", slug);
    }
}
