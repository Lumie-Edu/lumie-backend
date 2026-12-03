package com.lumie.content.application.service;

import com.lumie.content.application.dto.response.ReviewResponse;
import com.lumie.content.application.port.out.ReviewPersistencePort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(readOnly = true)
public class ReviewQueryService {

    private final ReviewPersistencePort reviewRepository;

    public PageResult<ReviewResponse> listReviews(PageQuery pageable) {
        log.debug("Listing reviews with pagination");
        return reviewRepository.findAll(pageable)
                .map(ReviewResponse::from);
    }
}
