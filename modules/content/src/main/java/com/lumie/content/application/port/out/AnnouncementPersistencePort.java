package com.lumie.content.application.port.out;

import com.lumie.content.domain.entity.Announcement;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import java.util.List;
import java.util.Optional;

public interface AnnouncementPersistencePort {
    PageResult<Announcement> findAllOrderByImportantDescCreatedAtDesc(PageQuery pageable);
    PageResult<Announcement> findByIsItAssetAnnouncementOrderByImportantDescCreatedAtDesc(Boolean isAsset, PageQuery pageable);
    PageResult<Announcement> findAcademyWide(PageQuery pageable);
    PageResult<Announcement> findVisibleToClasses(List<Long> classIds, PageQuery pageable);
    PageResult<Announcement> findAcademyWideByIsAsset(Boolean isAsset, PageQuery pageable);
    PageResult<Announcement> findVisibleToClassesByIsAsset(Boolean isAsset, List<Long> classIds, PageQuery pageable);
    List<Announcement> findImportantAcademyWide();
    List<Announcement> findImportantVisibleToClasses(List<Long> classIds);
    List<Announcement> findByIsItImportantAnnouncementTrue();
    Optional<Announcement> findById(Long id);
    boolean existsById(Long id);
    Announcement save(Announcement announcement);
    void flush();
    void deleteById(Long id);
}
