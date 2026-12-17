package com.lumie.exam.application.service;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.port.out.OmrServicePort;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.exam.domain.exception.OmrValidationException;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class OmrFormValidationService {
    private final OmrFormLibraryService library;
    private final OmrStoragePort storage;
    private final OmrServicePort grading;

    /** Validate the immutable source and server-owned geometry outside the write transaction. */
    public void check(Long id, Long version, OmrTemplateDocument edits, List<Integer> columns) {
        var draft = library.preview(id, version, edits);
        if (draft == null) return;
        var issues = grading.validateForm(storage.getObject(draft.key()), TenantContextHolder.getRequiredTenant(),
                draft.digest(), draft.document(), columns);
        if (!issues.isEmpty()) throw new OmrValidationException(issues);
    }
}
