package com.lumie.staff.adapter.in.internal;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.staff.api.StaffSessionAccess;
import com.lumie.staff.application.port.out.StaffPersistencePort;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class StaffSessionAccessAdapter implements StaffSessionAccess {

    private final StaffPersistencePort staffRepository;

    @Override
    @Transactional // The authentication decision must observe committed changes on the primary.
    public Optional<SessionAccess> findSessionAccess(long accountId) {
        TenantContextHolder.getRequiredTenantId();
        return staffRepository.findSessionAccess(accountId);
    }
}
