package com.lumie.auth.adapter.out.persistence;

import com.lumie.auth.api.AuthService.NamedAccount;
import com.lumie.auth.application.port.out.UserLookupPort;
import com.lumie.auth.domain.entity.User;
import com.lumie.auth.domain.vo.UserStatus;
import com.lumie.common.auth.Role;
import com.lumie.common.validation.LoginIdPolicy;
import com.lumie.common.tenant.TenantContextHolder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

import java.util.Optional;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Tenant-scoped JPA implementation of {@link UserLookupPort}.
 *
 * <p>All operations require {@code TenantContextHolder} to carry both slug and
 * tenant id so RLS can expose the matching rows in {@code users}. This adapter
 * does not read the root-entry {@code public.owner_directory}; use
 * {@code UserDirectoryPort} for that platform-scoped lookup.
 */
@Slf4j
@Component
@Primary
@RequiredArgsConstructor
public class UserPersistenceAdapter implements UserLookupPort {

    private final UserJpaRepository userRepository;

    @Override
    @Transactional(readOnly = true)
    public Map<Long, String> getAvatarSeeds(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) return Collections.emptyMap();
        return userRepository.findAvatarSeedsByIds(userIds).stream()
                .collect(Collectors.toMap(UserJpaRepository.UserAvatarRow::getId,
                        UserJpaRepository.UserAvatarRow::getAvatarSeed, (left, right) -> left));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, String> findDisplayNamesByIds(Collection<Long> userIds) {
        if (userIds.isEmpty()) return Map.of();
        Assert.state(TenantContextHolder.getTenantId() != null, "Tenant ID required for display names");
        return userRepository.findDisplayNamesByIds(userIds).stream()
                .collect(Collectors.toUnmodifiableMap(UserJpaRepository.UserDisplayNameRow::getId,
                        UserJpaRepository.UserDisplayNameRow::getName));
    }

    @Override
    @Transactional(readOnly = true)
    public List<com.lumie.auth.api.AuthService.AccountPhoneLink> findAccountLinksByPhones(Collection<String> canonicalPhones) {
        TenantContextHolder.getRequiredTenantId();
        return canonicalPhones.isEmpty() ? List.of() : userRepository.findAccountLinksByPhones(canonicalPhones);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, com.lumie.auth.api.AuthService.ReportContact> reportContacts(Collection<Long> accountIds) {
        TenantContextHolder.getRequiredTenantId();
        if (accountIds.isEmpty()) return Map.of();
        return userRepository.reportContacts(accountIds).stream().collect(Collectors.toUnmodifiableMap(
                UserJpaRepository.ReportContactRow::getId,
                row -> new com.lumie.auth.api.AuthService.ReportContact(row.getName(), row.getPhone())));
    }

    @Override
    @Transactional(readOnly = true)
    public List<NamedAccount> findAccountsByDisplayName(String name, int limit) {
        Assert.state(TenantContextHolder.getTenantId() != null, "Tenant ID required for display names");
        return userRepository.findByExactDisplayName(name, PageRequest.of(0, limit)).stream()
                .map(row -> new NamedAccount(row.getId(), row.getName()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> findAccountIdsByDisplayName(String name, int limit) {
        TenantContextHolder.getRequiredTenantId();
        return userRepository.findAccountIdsByExactDisplayName(name, PageRequest.of(0, limit));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> findActiveAccountIdsByDisplayName(String name, int limit) {
        TenantContextHolder.getRequiredTenantId();
        return userRepository.findAccountIdsByExactDisplayNameAndStatus(name, UserStatus.ACTIVE,
                PageRequest.of(0, limit));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, String> getUserRoles(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) return Collections.emptyMap();
        return userRepository.findRolesByIds(userIds).stream()
                .collect(Collectors.toMap(UserJpaRepository.UserRoleRow::getId,
                        row -> row.getRole().name()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserData> findByUserLoginId(String userLoginId) {
        log.debug("Looking up user by login ID: {}", userLoginId);
        return userRepository.findByUserLoginId(userLoginId)
                .map(this::toUserData);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserData> findById(Long userId) {
        log.debug("Looking up user by ID: {}", userId);
        return userRepository.findById(userId)
                .map(this::toUserData);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Role> findActiveRoleById(Long userId) {
        Assert.notNull(userId, "User ID must not be null");
        return userRepository.findRoleByIdAndStatus(userId, UserStatus.ACTIVE);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> findDisplayNameById(Long userId) {
        Assert.notNull(userId, "User ID must not be null");
        if (TenantContextHolder.getTenantId() == null) {
            return Optional.empty();
        }
        return userRepository.findDisplayNameById(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserData> findTenantOwner() {
        return userRepository.findFirstByRoleOrderByIdAsc(Role.OWNER).map(this::toUserData);
    }

    @Override
    @Transactional
    public UserData createUser(String userLoginId, String name, String phone, String passwordHash, Role role) {
        log.debug("Creating new user: {} in tenant: {}", userLoginId, TenantContextHolder.getTenant());

        User user = User.create(userLoginId, name, phone, passwordHash, role);
        User savedUser = userRepository.save(user);

        log.info("Created new user: {} (id={}) in tenant: {}",
                userLoginId, savedUser.getId(), TenantContextHolder.getTenant());

        return toUserData(savedUser);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsByUserLoginId(String userLoginId) {
        return userRepository.existsByUserLoginId(userLoginId);
    }

    @Override
    @Transactional
    public boolean deleteUser(Long userId) {
        log.debug("Deleting user by ID: {}", userId);
        return userRepository.findById(userId)
                .map(user -> {
                    userRepository.delete(user);
                    log.info("Deleted user: {}", userId);
                    return true;
                })
                .orElse(false);
    }

    @Override
    @Transactional
    public boolean resetPassword(Long userId, String newPasswordHash) {
        log.debug("Resetting password for user ID: {}", userId);
        return userRepository.findById(userId)
                .map(user -> {
                    user.resetPassword(newPasswordHash);
                    userRepository.save(user);
                    log.info("Password reset for user: {}", userId);
                    return true;
                })
                .orElse(false);
    }

    @Override
    @Transactional
    public ChangeLoginIdResult changeLoginId(Long userId, String newLoginId) {
        log.debug("Changing login ID for user ID: {}", userId);
        if (!LoginIdPolicy.isValid(newLoginId)) {
            return new ChangeLoginIdResult(false, "Invalid login ID format", null);
        }
        if (userRepository.existsByUserLoginId(newLoginId)) {
            return new ChangeLoginIdResult(false, "Login ID already in use: " + newLoginId, null);
        }
        return userRepository.findById(userId)
                .map(user -> {
                    user.changeLoginId(newLoginId);
                    userRepository.save(user);
                    log.info("Login ID changed for user: {}", userId);
                    return new ChangeLoginIdResult(true, "Login ID changed successfully", newLoginId);
                })
                .orElse(new ChangeLoginIdResult(false, "User not found: " + userId, null));
    }

    @Override
    @Transactional
    public boolean updateProfile(Long userId, String name, String phone, String email) {
        return userRepository.findById(userId)
                .map(user -> {
                    user.updateProfile(name, phone, email);
                    userRepository.save(user);
                    return true;
                })
                .orElse(false);
    }

    @Override
    @Transactional
    public boolean updateIdentity(Long userId, String name, String phone, String email) {
        return userRepository.findById(userId)
                .map(user -> {
                    user.updateIdentity(name, phone, email);
                    userRepository.save(user);
                    return true;
                })
                .orElse(false);
    }

    @Override
    @Transactional
    public boolean updateAvatarSeed(Long userId, String avatarSeed) {
        log.debug("Updating avatar seed for user ID: {}", userId);
        return userRepository.findById(userId)
                .map(user -> {
                    user.setAvatarSeed(avatarSeed);
                    userRepository.save(user);
                    log.info("Avatar seed updated for user: {}", userId);
                    return true;
                })
                .orElse(false);
    }

    private UserData toUserData(User user) {
        Long tenantId = TenantContextHolder.getTenantId();
        return new UserData(
                user.getId(),
                user.getUserLoginId(),
                user.getName(),
                user.getPhone(),
                user.getEmail(),
                user.getPasswordHash(),
                user.getRole(),
                tenantId,
                user.isEnabled(),
                user.getAvatarSeed(),
                user.getCreatedAt(),
                user.getUpdatedAt()
        );
    }
}
