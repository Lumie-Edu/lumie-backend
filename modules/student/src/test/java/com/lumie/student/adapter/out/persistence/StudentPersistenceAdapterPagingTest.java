package com.lumie.student.adapter.out.persistence;

import com.lumie.common.paging.PageQuery;
import com.lumie.student.domain.entity.Student;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class StudentPersistenceAdapterPagingTest {

    @Mock private StudentJpaRepository repository;
    @Mock private EntityManager entityManager;
    @InjectMocks private StudentPersistenceAdapter adapter;

    @Test
    void pagingUsesSpringRepositoryAndDetachesStudentsForDeletion() {
        var unsorted = PageQuery.of(0, 20, List.of());
        var sorted = PageQuery.of(0, 20,
                List.of(new PageQuery.Order("name", PageQuery.Direction.ASC)));
        given(repository.findAll(any(Pageable.class))).willAnswer(invocation -> {
            Pageable page = invocation.getArgument(0);
            return Page.<Student>empty(page);
        });
        given(repository.findAll(any(Specification.class), any(Pageable.class))).willAnswer(invocation -> {
            Pageable page = invocation.getArgument(1);
            return Page.<Student>empty(page);
        });

        assertThat(adapter.findAll(unsorted).items()).isEmpty();
        assertThat(adapter.search(null, null, null, null, unsorted).items()).isEmpty();
        assertThat(adapter.search(null, null, null, null, sorted).items()).isEmpty();
        Student student = Student.create(7L, "student-7", "Rumi", null, null, null, null, null);
        adapter.detachForLinkedAccountDeletion(student);
        verify(entityManager).detach(student);
    }
}
