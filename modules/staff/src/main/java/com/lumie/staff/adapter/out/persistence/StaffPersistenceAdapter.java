package com.lumie.staff.adapter.out.persistence;

import com.lumie.staff.api.StaffSessionAccess.SessionAccess;
import com.lumie.staff.api.StaffService.TerminationCandidate;
import com.lumie.staff.application.port.out.StaffPersistencePort;
import com.lumie.staff.domain.entity.Staff;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import com.lumie.common.adapter.paging.SpringPaging;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class StaffPersistenceAdapter implements StaffPersistencePort {
    private final StaffJpaRepository repository;
    @Override public Optional<Staff> findById(Long id) { return repository.findById(id); }
    @Override public Optional<Staff> findByUserId(Long userId) { return repository.findByUserId(userId); }
    @Override
    public List<Long> findActiveStaffIdsByUserIds(List<Long> userIds) {
        return repository.findActiveStaffIdsByUserIds(userIds);
    }

    @Override
    public Optional<TerminationCandidate> findTerminationCandidate(long accountId) {
        return repository.findTerminationCandidate(accountId);
    }

    @Override
    public Optional<Long> findAccountIdByStaffId(long staffId) {
        return repository.findAccountIdByStaffId(staffId);
    }

    @Override
    public List<Boolean> findStaffActivationByAccountIds(List<Long> accountIds) {
        return repository.findStaffActivationByAccountIds(accountIds);
    }

    @Override
    public Optional<SessionAccess> findSessionAccess(long accountId) {
        return repository.findSessionAccess(accountId);
    }

    @Override public Optional<Long> findActiveStaffIdByUserId(Long userId) {
        return repository.findActiveStaffIdByUserId(userId);
    }
    @Override public Optional<Staff> findByUserLoginId(String userLoginId) { return repository.findByUserLoginId(userLoginId); }
    @Override public boolean existsByUserLoginId(String userLoginId) { return repository.existsByUserLoginId(userLoginId); }
    @Override public boolean existsByCanonicalPhone(String phone) { return repository.existsByCanonicalPhone(phone); }
    @Override public boolean existsByCanonicalPhoneAndIdNot(String phone, Long excludeId) {
        return repository.existsByCanonicalPhoneAndIdNot(phone, excludeId);
    }
    @Override public long countByIsActive(Boolean isActive) { return repository.countByIsActive(isActive); }
    @Override public List<Object[]> countGroupedByRoleAndIsActive(Boolean isActive) {
        return repository.countGroupedByRoleAndIsActive(isActive);
    }
    @Override public PageResult<Staff> search(Boolean isActive, String search, PageQuery page) {
        return searchExcludingUserId(isActive, search, null, page);
    }
    @Override public PageResult<Staff> searchExcludingUserId(Boolean isActive, String search, Long excludedUserId, PageQuery page) {
        Specification<Staff> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (excludedUserId != null) predicates.add(cb.notEqual(root.get("userId"), excludedUserId));
            if (isActive != null) predicates.add(cb.equal(root.get("isActive"), isActive));
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(cb.like(cb.lower(root.get("canonicalName")), pattern),
                        cb.like(cb.lower(root.get("userLoginId")), pattern),
                        cb.like(cb.lower(root.get("canonicalEmail")), pattern)));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        Pageable pageable = SpringPaging.toPageable(page);
        if (pageable.isUnpaged() || pageable.getSort().isUnsorted()) return SpringPaging.from(repository.findAll(spec, pageable));
        var orders = pageable.getSort().stream()
                .map(order -> switch (order.getProperty()) {
                    case "name" -> order.withProperty("canonicalName");
                    case "employmentStatus" -> order.withProperty("isActive")
                            .with(order.isAscending() ? Sort.Direction.DESC : Sort.Direction.ASC);
                    default -> order;
                })
                .toList();
        Pageable sortedPageable = new OffsetPageable(pageable.getPageNumber(), pageable.getPageSize(),
                pageable.getOffset(), Sort.by(orders));
        return SpringPaging.from(repository.findAll(spec, sortedPageable));
    }
    @Override public Staff save(Staff staff) { return repository.save(staff); }
    @Override public void delete(Staff staff) { repository.delete(staff); }

    private record OffsetPageable(int pageNumber, int pageSize, long offset, Sort sort) implements Pageable {
        @Override public boolean isPaged() { return true; }
        @Override public boolean isUnpaged() { return false; }
        @Override public int getPageNumber() { return pageNumber; }
        @Override public int getPageSize() { return pageSize; }
        @Override public long getOffset() { return offset; }
        @Override public Sort getSort() { return sort; }
        @Override public Pageable next() { return new OffsetPageable(pageNumber + 1, pageSize, offset + pageSize, sort); }
        @Override public Pageable previousOrFirst() {
            return hasPrevious()
                    ? new OffsetPageable(pageNumber - 1, pageSize, Math.max(0, offset - pageSize), sort)
                    : first();
        }
        @Override public Pageable first() { return new OffsetPageable(0, pageSize, 0, sort); }
        @Override public Pageable withPage(int nextPage) {
            return new OffsetPageable(nextPage, pageSize, (long) nextPage * pageSize, sort);
        }
        @Override public boolean hasPrevious() { return pageNumber > 0; }
    }
}
