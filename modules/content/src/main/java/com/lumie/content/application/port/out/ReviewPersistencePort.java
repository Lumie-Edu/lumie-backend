package com.lumie.content.application.port.out;

import com.lumie.content.domain.entity.Review;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;

public interface ReviewPersistencePort {
    Review save(Review review);
    boolean existsById(Long id);
    void deleteById(Long id);
    PageResult<Review> findAll(PageQuery pageable);
}
