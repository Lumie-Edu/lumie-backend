package com.lumie.auth.adapter.out.persistence;

import com.lumie.auth.adapter.in.internal.AuthServiceAdapter;
import com.lumie.auth.api.AuthService.AccountPhoneLink;
import com.lumie.auth.api.AuthService.NamedAccount;
import com.lumie.auth.api.AuthService.ReportContact;
import com.lumie.auth.application.port.out.SessionPersistencePort;
import com.lumie.auth.domain.vo.UserStatus;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatbotAccountLookupBoundaryTest {
    private final UserJpaRepository repository = mock(UserJpaRepository.class);
    private final AuthServiceAdapter auth = new AuthServiceAdapter(new UserPersistenceAdapter(repository),
            mock(PasswordEncoder.class), mock(SessionPersistencePort.class));

    @Test
    void projectsOnlyNamesAndIdentifiersAndRequiresActiveStatusForActiveLookup() {
        var name = mock(UserJpaRepository.UserDisplayNameRow.class);
        when(name.getId()).thenReturn(21L);
        when(name.getName()).thenReturn("학생");
        when(repository.findByExactDisplayName("학생", PageRequest.of(0, 5))).thenReturn(List.of(name));
        when(repository.findDisplayNamesByIds(List.of(21L))).thenReturn(List.of(name));
        when(repository.findAccountIdsByExactDisplayName("학생", PageRequest.of(0, 5))).thenReturn(List.of(21L, 22L));
        when(repository.findAccountIdsByExactDisplayNameAndStatus("학생", UserStatus.ACTIVE, PageRequest.of(0, 5)))
                .thenReturn(List.of(21L));

        TenantContextHolder.withinContext("test", 7L, () -> {
            assertThat(auth.findAccountsByDisplayName("  학생  ", 5)).containsExactly(new NamedAccount(21L, "학생"));
            assertThat(auth.findAccountIdsByDisplayName(" 학생 ", 5)).containsExactly(21L, 22L);
            assertThat(auth.findActiveAccountIdsByDisplayName(" 학생 ", 5)).containsExactly(21L);
            assertThat(auth.getUserDisplayNames(List.of(21L))).isEqualTo(Map.of(21L, "학생"));
            assertThat(auth.getUserDisplayNames(List.of())).isEmpty();
        });
    }

    @Test
    void emptyContactFiltersReturnNoRowsAndNonemptyFiltersPreserveScope() {
        var row = mock(UserJpaRepository.ReportContactRow.class);
        when(row.getId()).thenReturn(21L);
        when(row.getName()).thenReturn("학생");
        when(row.getPhone()).thenReturn("01000001111");
        when(repository.reportContacts(List.of(21L))).thenReturn(List.of(row));
        when(repository.findAccountLinksByPhones(List.of("01000001111")))
                .thenReturn(List.of(new AccountPhoneLink(21, "01000001111")));

        TenantContextHolder.withinContext("test", 7L, () -> {
            assertThat(auth.reportContacts(List.of())).isEmpty();
            assertThat(auth.findAccountLinksByPhones(List.of())).isEmpty();
            assertThat(auth.reportContacts(List.of(21L))).isEqualTo(Map.of(21L, new ReportContact("학생", "01000001111")));
            assertThat(auth.findAccountLinksByPhones(List.of("01000001111")))
                    .containsExactly(new AccountPhoneLink(21, "01000001111"));
            assertThatThrownBy(() -> auth.findAccountLinksByPhones(Collections.nCopies(1001, "01000001111")))
                    .isInstanceOf(BusinessException.class);
        });
    }

    static Stream<Arguments> invalidSearches() {
        return Stream.of(Arguments.of(null, 5), Arguments.of("  ", 5), Arguments.of("x".repeat(201), 5),
                Arguments.of("학생", 0), Arguments.of("학생", 1002));
    }

    @ParameterizedTest
    @MethodSource("invalidSearches")
    void invalidNameSearchesFailBeforeQueryingAccounts(String name, int limit) {
        assertThatThrownBy(() -> auth.findAccountsByDisplayName(name, limit)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> auth.findAccountIdsByDisplayName(name, limit)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> auth.findActiveAccountIdsByDisplayName(name, limit)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void aNonemptyProjectionWithoutTenantContextFailsClosed() {
        assertThatThrownBy(() -> auth.getUserDisplayNames(List.of(21L))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> auth.findAccountsByDisplayName("학생", 5)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(repository);
    }
}
