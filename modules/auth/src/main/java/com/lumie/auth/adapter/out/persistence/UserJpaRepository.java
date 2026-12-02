package com.lumie.auth.adapter.out.persistence;

import com.lumie.auth.domain.entity.User;
import com.lumie.auth.domain.vo.UserStatus;
import com.lumie.common.auth.Role;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * JPA repository for RLS-scoped {@link User} rows.
 *
 * <p>Queries run against the regular {@code users} table with
 * {@code app.tenant_id} bound by {@code TenantContextHolder}; root-entry owner
 * lookup uses {@code public.owner_directory} through {@code UserDirectoryPort}.
 */
@Repository
public interface UserJpaRepository extends JpaRepository<User, Long> {

    Optional<User> findByUserLoginId(String userLoginId);

    @Query("SELECT u.role FROM User u WHERE u.id = :userId AND u.status = :status")
    Optional<Role> findRoleByIdAndStatus(@Param("userId") Long userId, @Param("status") UserStatus status);

    @Query("SELECT u.name FROM User u WHERE u.id = :userId")
    Optional<String> findDisplayNameById(@Param("userId") Long userId);

    Optional<User> findFirstByRoleOrderByIdAsc(Role role);

    boolean existsByUserLoginId(String userLoginId);

    @Query("SELECT u.id AS id, u.avatarSeed AS avatarSeed FROM User u WHERE u.id IN :ids AND u.avatarSeed IS NOT NULL")
    List<UserAvatarRow> findAvatarSeedsByIds(@Param("ids") Collection<Long> ids);

    @Query("SELECT u.id AS id, u.role AS role FROM User u WHERE u.id IN :ids")
    List<UserRoleRow> findRolesByIds(@Param("ids") Collection<Long> ids);

    @Query("SELECT u.id AS id, u.name AS name FROM User u WHERE u.id IN :ids")
    List<UserDisplayNameRow> findDisplayNamesByIds(@Param("ids") Collection<Long> ids);

    @Query("""
            SELECT u.id AS id, u.name AS name FROM User u
            WHERE lower(u.name) = lower(:name) ORDER BY u.id
            """)
    List<UserDisplayNameRow> findByExactDisplayName(
            @Param("name") String name, org.springframework.data.domain.Pageable pageable);

    @Query("""
            SELECT u.id FROM User u
            WHERE lower(u.name) = lower(:name) AND u.status = :status ORDER BY u.id
            """)
    List<Long> findAccountIdsByExactDisplayNameAndStatus(@Param("name") String name,
            @Param("status") UserStatus status, org.springframework.data.domain.Pageable pageable);

    @Query("SELECT u.id FROM User u WHERE lower(u.name) = lower(:name) ORDER BY u.id")
    List<Long> findAccountIdsByExactDisplayName(@Param("name") String name, org.springframework.data.domain.Pageable pageable);

    @Query("SELECT new com.lumie.auth.api.AuthService$AccountPhoneLink(u.id, u.phone) FROM User u WHERE u.phone IN :phones")
    List<com.lumie.auth.api.AuthService.AccountPhoneLink> findAccountLinksByPhones(@Param("phones") Collection<String> phones);

    @Query("select u.id as id, u.name as name, u.phone as phone from User u where u.id in :ids")
    List<ReportContactRow> reportContacts(@Param("ids") Collection<Long> ids);

    interface ReportContactRow {
        Long getId();
        String getName();
        String getPhone();
    }

    interface UserDisplayNameRow {
        Long getId();
        String getName();
    }

    interface UserAvatarRow {
        Long getId();
        String getAvatarSeed();
    }

    interface UserRoleRow {
        Long getId();
        Role getRole();
    }
}
