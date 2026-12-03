package com.lumie.content.application.service;

import com.lumie.classroom.api.ClassService;
import com.lumie.common.auth.Role;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.content.domain.entity.Announcement;
import com.lumie.content.domain.entity.AnnouncementClassTarget;
import com.lumie.content.domain.vo.AnnouncementAudienceScope;
import com.lumie.content.application.port.out.AnnouncementClassTargetPersistencePort;
import com.lumie.content.application.port.out.AnnouncementReadPersistencePort;
import com.lumie.content.application.port.out.AnnouncementPersistencePort;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.lumie.common.paging.PageResult;
import com.lumie.common.paging.PageQuery;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
@DisplayName("AnnouncementQueryService 테스트")
class AnnouncementQueryServiceTest {

    @Mock private AnnouncementPersistencePort announcementRepository;
    @Mock private AnnouncementClassTargetPersistencePort classTargetRepository;
    @Mock private AnnouncementReadPersistencePort announcementReadRepository;
    @Mock private StaffService staffService;
    @Mock private StudentService studentService;
    @Mock private ClassService classService;
    @InjectMocks private AnnouncementQueryService queryService;

    @BeforeEach
    void setUpContext() {
        TenantContextHolder.setTenant("test-tenant");
        UserContextHolder.setUserRole(Role.OWNER);
    }

    @AfterEach
    void tearDownContext() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
    }

    @Test
    @DisplayName("삭제된 직원 작성자는 '삭제된 직원'으로 반환한다")
    void listAnnouncements_deletedAuthorName() {
        Announcement announcement = announcement(1L, 900L);
        given(announcementRepository.findAllOrderByImportantDescCreatedAtDesc(PageQuery.of(0, 20, List.of())))
                .willReturn(PageResult.of(List.of(announcement), PageQuery.of(0, 20, List.of()), 1));
        given(classTargetRepository.findByAnnouncementIdIn(List.of(1L))).willReturn(List.of());
        given(staffService.getStaffByUserId("test-tenant", 900L)).willReturn(Optional.empty());

        var response = queryService.listAnnouncements(null, PageQuery.of(0, 20, List.of()));

        assertThat(response.items().get(0).authorName()).isEqualTo("삭제된 직원");
    }

    @Test
    @DisplayName("읽은 학생을 찾을 수 없으면 '삭제된 학생'으로 반환한다")
    void getAnnouncementReaders_deletedStudentName() {
        Announcement announcement = announcement(1L, 900L);
        given(announcementRepository.findById(1L)).willReturn(Optional.of(announcement));
        given(announcementReadRepository.findUserIdsByAnnouncementId(1L)).willReturn(List.of(100L));
        given(studentService.getStudentsByUserIds("test-tenant", List.of(100L)))
                .willReturn(new StudentService.StudentListData(List.of(), 0, 0, 0));

        List<String> readers = queryService.getAnnouncementReaders(1L);

        assertThat(readers).containsExactly("삭제된 학생");
    }

    @Test
    void visibilityLookupUsesTheRequestedStudentRatherThanTheCurrentActor() {
        given(announcementRepository.findById(9L)).willReturn(Optional.of(
                announcement(9L, 1L, AnnouncementAudienceScope.TARGETED)));
        given(classTargetRepository.findByAnnouncementId(9L))
                .willReturn(List.of(AnnouncementClassTarget.create(9L, 7L)));
        given(studentService.getStudentsByUserIds("test-tenant", List.of(200L)))
                .willReturn(new StudentService.StudentListData(
                        List.of(new StudentService.StudentData(42L, 200L, "학생", "01012345678", true, null, null)),
                        1, 0, 1));
        given(classService.getClassesByStudent("test-tenant", 42L, 0, 1000))
                .willReturn(new ClassService.ClassListData(
                        List.of(new ClassService.ClassData(7L, "수업", 1L, null, null, null)),
                        1, 0, 1));

        assertThat(queryService.canUserViewAnnouncement(9L, "STUDENT", 200L)).isTrue();
    }

    @Test
    void targetlessRestrictedAnnouncementDoesNotBecomePublic() {
        given(announcementRepository.findById(10L)).willReturn(Optional.of(
                announcement(10L, 1L, AnnouncementAudienceScope.TARGETED)));

        assertThat(queryService.canUserViewAnnouncement(10L, "STUDENT", 200L)).isFalse();
        assertThat(queryService.canUserViewAnnouncement(10L, "OWNER", 200L)).isTrue();
    }

    private static Announcement announcement(Long id, Long authorId) {
        return announcement(id, authorId, AnnouncementAudienceScope.ALL);
    }

    private static Announcement announcement(Long id, Long authorId, AnnouncementAudienceScope scope) {
        Announcement announcement = Announcement.create(authorId, "공지", "내용", false, false, scope);
        ReflectionTestUtils.setField(announcement, "id", id);
        return announcement;
    }
}
