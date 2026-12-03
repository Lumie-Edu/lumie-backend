package com.lumie.student.adapter.in.internal;

import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import com.lumie.student.application.port.out.StudentPersistencePort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class StudentServiceAdapterTest {

    @Mock private StudentPersistencePort studentRepository;
    @InjectMocks private StudentServiceAdapter adapter;

    @Test
    void searchUserIdsReturnsAnEmptyListWhenThePageHasNoStudents() {
        PageQuery pageable = PageQuery.of(0, 1000, List.of());
        given(studentRepository.search(null, "Rumi", null, null, pageable))
                .willReturn(PageResult.of(List.of(), pageable, 0));

        assertThat(adapter.searchUserIds("tenant", "Rumi")).isEmpty();
    }
}
