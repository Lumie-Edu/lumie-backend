package com.lumie.classroom.application.service;

import com.lumie.common.adapter.paging.SpringPaging;

import com.lumie.classroom.application.dto.ClassEnrollmentResponse;
import com.lumie.classroom.application.dto.ClassResponse;
import com.lumie.classroom.domain.entity.ClassEnrollment;
import com.lumie.classroom.domain.entity.ClassEntity;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.exception.CommonErrorCode;
import com.lumie.staff.api.StaffService;
import com.lumie.classroom.application.port.out.ClassEnrollmentPersistencePort;
import com.lumie.classroom.application.port.out.ClassPersistencePort;
import com.lumie.classroom.domain.vo.ClassSearchCriteria;
import com.lumie.classroom.domain.vo.EnrollmentStatus;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.common.test.ReflectionTestUtils;
import com.lumie.common.test.TenantContextExtension;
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
import org.springframework.data.domain.PageRequest;
import com.lumie.common.paging.PageQuery;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith({MockitoExtension.class, TenantContextExtension.class})
@DisplayName("ClassQueryService 테스트")
class ClassQueryServiceTest {

    @Mock private ClassPersistencePort classRepository;
    @Mock private ClassEnrollmentPersistencePort enrollmentRepository;
    @Mock private StaffService staffService;
    @Mock private StudentService studentService;
    @InjectMocks private ClassQueryService queryService;

    @BeforeEach
    void setUpUser() {
        UserContextHolder.setUserId(100L);
    }

    @AfterEach
    void tearDownUser() {
        UserContextHolder.clear();
    }

    @Test
    @DisplayName("getClass 성공 시 ClassResponse를 반환한다")
    void getClass_success() throws Exception {
        ClassEntity entity = buildClassEntity(1L);
        given(classRepository.findById(1L)).willReturn(Optional.of(entity));

        ClassResponse response = queryService.getClass(1L);

        assertThat(response.id()).isEqualTo(1L);
        assertThat(response.name()).isEqualTo("수학 기초반");
        assertThat(response.teacherName()).isEqualTo("삭제된 강사");
    }

    @Test
    @DisplayName("getClass 존재하지 않으면 ClassNotFoundException이 발생한다")
    void getClass_notFound_throwsException() {
        given(classRepository.findById(999L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> queryService.getClass(999L))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("getClass 미배정 수업은 teacherName을 null로 반환한다")
    void getClass_unassignedTeacher_returnsNullTeacherName() throws Exception {
        ClassEntity entity = buildClassEntity(1L);
        ReflectionTestUtils.setField(entity, "teacherId", null);
        given(classRepository.findById(1L)).willReturn(Optional.of(entity));

        ClassResponse response = queryService.getClass(1L);

        assertThat(response.teacherName()).isNull();
    }

    @Test
    @DisplayName("getClass 삭제된 강사 수업은 teacherName을 '삭제된 강사'로 반환한다")
    void getClass_deletedTeacher_returnsDeletedTeacherName() throws Exception {
        ClassEntity entity = buildClassEntity(1L);
        ReflectionTestUtils.setField(entity, "teacherId", null);
        ReflectionTestUtils.setField(entity, "teacherDeleted", true);
        given(classRepository.findById(1L)).willReturn(Optional.of(entity));

        ClassResponse response = queryService.getClass(1L);

        assertThat(response.teacherName()).isEqualTo("삭제된 강사");
    }

    @Test
    @DisplayName("listClasses 성공 시 페이지네이션된 결과를 반환한다")
    void listClasses_success() throws Exception {
        ClassEntity entity = buildClassEntity(1L);
        PageQuery pageable = PageQuery.of(0, 20, List.of());
        PageResult<ClassEntity> page = PageResult.of(List.of(entity), pageable, 1);

        given(classRepository.findAll(any(ClassSearchCriteria.class), eq(pageable))).willReturn(page);

        PageResult<ClassResponse> response = queryService.listClasses(null, null, pageable);

        assertThat(response.items()).hasSize(1);
    }

    @Test
    @DisplayName("listClasses 필터 조건을 ClassSearchCriteria로 전달한다")
    void listClasses_withFilters() throws Exception {
        PageQuery pageable = PageQuery.of(0, 20, List.of());
        PageResult<ClassEntity> emptyPage = PageResult.of(List.of(), pageable, 0);

        given(classRepository.findAll(any(ClassSearchCriteria.class), eq(pageable))).willReturn(emptyPage);

        PageResult<ClassResponse> response = queryService.listClasses(10L, "수학", pageable);

        assertThat(response.items()).isEmpty();
    }

    @Test
    @DisplayName("getClassesByTeacher 성공 시 해당 강사의 수업 목록을 반환한다")
    void getClassesByTeacher_success() throws Exception {
        ClassEntity entity = buildClassEntity(1L);
        PageQuery pageable = PageQuery.of(0, 20, List.of());
        PageResult<ClassEntity> page = PageResult.of(List.of(entity), pageable, 1);

        given(classRepository.findByTeacherId(10L, pageable)).willReturn(page);

        PageResult<ClassResponse> response = queryService.getClassesByTeacher(10L, pageable);

        assertThat(response.items()).hasSize(1);
    }

    @Test
    @DisplayName("getClassesByStudent 성공 시 해당 학생의 수업 목록을 반환한다")
    void getClassesByStudent_success() throws Exception {
        ClassEntity classEntity = buildClassEntity(1L);

        PageQuery pageable = PageQuery.of(0, 20, List.of());
        PageResult<ClassEntity> page = PageResult.of(List.of(classEntity), pageable, 1);

        given(classRepository.findEnrolledClassesByStudentIdAndStatus(42L, EnrollmentStatus.ENROLLED, pageable))
                .willReturn(page);

        PageResult<ClassResponse> response = queryService.getClassesByStudent(42L, pageable);

        assertThat(response.items()).hasSize(1);
    }

    @Test
    @DisplayName("getActiveEnrolledStudentIds는 재원 상태의 학생 ID를 조회한다")
    void getActiveEnrolledStudentIds_returnsEnrolledStudentIds() {
        given(enrollmentRepository.findStudentIdsByStatus(EnrollmentStatus.ENROLLED))
                .willReturn(List.of(10L, 20L));

        List<Long> response = queryService.getActiveEnrolledStudentIds();

        assertThat(response).containsExactly(10L, 20L);
        verify(enrollmentRepository).findStudentIdsByStatus(EnrollmentStatus.ENROLLED);
    }

    @Test
    @DisplayName("getClassesByStudent는 name 정렬을 수업 조회 쿼리에 그대로 전달한다")
    void getClassesByStudent_nameSort_queriesClassesByName() throws Exception {
        ClassEntity classEntity = buildClassEntity(1L);

        PageQuery requestPageable = SpringPaging.from(PageRequest.of(0, 20, Sort.by("name").ascending()));
        PageResult<ClassEntity> page = PageResult.of(List.of(classEntity), requestPageable, 1);

        given(classRepository.findEnrolledClassesByStudentIdAndStatus(42L, EnrollmentStatus.ENROLLED, requestPageable))
                .willReturn(page);

        PageResult<ClassResponse> response = queryService.getClassesByStudent(42L, requestPageable);

        assertThat(response.items()).hasSize(1);
    }

    @Test
    @DisplayName("getClassesForCurrentStudent는 현재 사용자 ID로 학생을 찾아 수업 목록을 반환한다")
    void getClassesForCurrentStudent_success() throws Exception {
        ClassEntity classEntity = buildClassEntity(1L);

        PageQuery pageable = PageQuery.of(0, 20, List.of());
        PageResult<ClassEntity> page = PageResult.of(List.of(classEntity), pageable, 1);

        given(studentService.getStudentsByUserIds("test-tenant", List.of(100L)))
                .willReturn(studentList(42L));
        given(classRepository.findEnrolledClassesByStudentIdAndStatus(42L, EnrollmentStatus.ENROLLED, pageable))
                .willReturn(page);

        PageResult<ClassResponse> response = queryService.getClassesForCurrentStudent(pageable);

        assertThat(response.items()).hasSize(1);
        assertThat(response.items().get(0).id()).isEqualTo(1L);
    }

    @Test
    @DisplayName("getClassesForCurrentStudent는 현재 사용자에 연결된 학생이 없으면 404를 반환한다")
    void getClassesForCurrentStudent_withoutStudent_throws() {
        given(studentService.getStudentsByUserIds("test-tenant", List.of(100L)))
                .willReturn(new StudentService.StudentListData(List.of(), 0, 0, 0));

        assertThatThrownBy(() -> queryService.getClassesForCurrentStudent(SpringPaging.from(PageRequest.of(0, 20))))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(CommonErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    @DisplayName("getEnrollments 성공 시 수강생 목록을 반환한다")
    void getEnrollments_success() throws Exception {
        ClassEntity classEntity = buildClassEntity(1L);
        ClassEnrollment enrollment = ClassEnrollment.create(classEntity, 42L);
        ReflectionTestUtils.setField(enrollment, "id", 10L);

        PageQuery pageable = PageQuery.of(0, 20, List.of());
        PageResult<ClassEnrollment> page = PageResult.of(List.of(enrollment), pageable, 1);

        given(enrollmentRepository.findByClassEntityId(1L, pageable)).willReturn(page);

        PageResult<ClassEnrollmentResponse> response = queryService.getEnrollments(1L, pageable);

        assertThat(response.items()).hasSize(1);
        assertThat(response.items().get(0).studentId()).isEqualTo(42L);
    }

    @Test
    @DisplayName("hasActiveEnrollment은 ENROLLED 수강 이력이 있으면 true를 반환한다")
    void hasActiveEnrollment_returnsRepositoryResult() {
        given(enrollmentRepository.existsByStudentIdAndStatus(42L, EnrollmentStatus.ENROLLED)).willReturn(true);

        assertThat(queryService.hasActiveEnrollment(42L)).isTrue();
    }

    @Test
    @DisplayName("hasAssignedClasses는 담당 수업이 있으면 true를 반환한다")
    void hasAssignedClasses_returnsRepositoryResult() {
        given(classRepository.existsByTeacherId(10L)).willReturn(true);

        assertThat(queryService.hasAssignedClasses(10L)).isTrue();
    }

    // -- helpers --

    private ClassEntity buildClassEntity(Long id) throws Exception {
        ClassEntity entity = ClassEntity.create(
                "수학 기초반", 10L, null, "설명");
        ReflectionTestUtils.setField(entity, "id", id);
        return entity;
    }

    private static StudentService.StudentListData studentList(Long studentId) {
        StudentService.StudentData student = new StudentService.StudentData(
                studentId,
                100L,
                "학생",
                "010-0000-0000",
                true,
                null,
                null
        );
        return new StudentService.StudentListData(List.of(student), 1, 0, 1);
    }
}
