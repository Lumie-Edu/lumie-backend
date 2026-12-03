package com.lumie.classroom.adapter.in.web;

import com.lumie.common.adapter.paging.SpringPaging;

import com.lumie.common.auth.Role;
import com.lumie.common.tenant.UserContextHolder;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.lumie.classroom.application.dto.ClassResponse;
import com.lumie.classroom.application.dto.CreateClassRequest;
import com.lumie.classroom.application.dto.UpdateClassRequest;
import com.lumie.classroom.application.service.ClassCommandService;
import com.lumie.classroom.application.service.ClassQueryService;
import com.lumie.classroom.domain.exception.ClassErrorCode;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.lumie.common.paging.PageResult;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("ClassController 테스트")
class ClassControllerTest {

    @Mock private ClassCommandService commandService;
    @Mock private ClassQueryService queryService;
    @InjectMocks private ClassController controller;

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @BeforeEach
    void setUp() {
        UserContextHolder.setUserRole(Role.INSTRUCTOR);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();
    }

    @Test
    @DisplayName("POST /v1/classes - 수업 생성 시 201을 반환한다")
    void createClass_returns201() throws Exception {
        ClassResponse response = buildClassResponse(1L);
        given(commandService.createClass(any(CreateClassRequest.class))).willReturn(response);

        CreateClassRequest request = new CreateClassRequest(
                "수학 기초반", 10L, null, "설명");

        mockMvc.perform(post("/v1/classes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.name").value("수학 기초반"));
    }

    @Test
    @DisplayName("GET /v1/classes - 수업 목록 조회 시 200을 반환한다")
    void listClasses_returns200() throws Exception {
        ClassResponse response = buildClassResponse(1L);
        PageResult<ClassResponse> page = SpringPaging.from(new PageImpl<>(List.of(response), PageRequest.of(0, 20), 1));

        given(queryService.listClasses(any(), any(), any())).willReturn(page);

        mockMvc.perform(get("/v1/classes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(1))
                .andExpect(jsonPath("$.items[0].name").value("수학 기초반"));
    }

    @Test
    @DisplayName("GET /v1/classes - 학생은 직원 수업 목록에 접근하지 못한다")
    void studentCannotListStaffClasses() throws Exception {
        UserContextHolder.setUserRole(Role.STUDENT);

        mockMvc.perform(get("/v1/classes"))
                .andExpect(status().isForbidden());

        verify(queryService, never()).listClasses(any(), any(), any());
    }

    @Test
    void studentIsDeniedAtEntryToEveryStaffClassHandler() throws Exception {
        UserContextHolder.setUserRole(Role.STUDENT);
        for (Method handler : ClassController.class.getDeclaredMethods()) {
            if (!isMappedHandler(handler) || handler.getName().equals("getClassesForCurrentStudent")) {
                continue;
            }
            try {
                handler.invoke(controller, new Object[handler.getParameterCount()]);
                throw new AssertionError("Expected 403 at route entry for " + handler.getName());
            } catch (InvocationTargetException exception) {
                assertThat(exception.getCause()).isInstanceOf(BusinessException.class);
            }
        }
        verifyNoInteractions(commandService, queryService);
    }

    @Test
    void instructorCanEnterEveryClassHandlerIncludingStudentSelfRead() throws Exception {
        UserContextHolder.setUserRole(Role.INSTRUCTOR);
        PageResult<ClassResponse> emptyPage = SpringPaging.from(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));
        given(queryService.listClasses(any(), any(), any())).willReturn(emptyPage);
        given(queryService.getClassesForCurrentStudent(any())).willReturn(emptyPage);
        given(queryService.getClassesByTeacher(any(), any())).willReturn(emptyPage);
        given(queryService.getClassesByStudent(any(), any())).willReturn(emptyPage);

        for (Method handler : ClassController.class.getDeclaredMethods()) {
            if (!isMappedHandler(handler)) continue;
            Object result = handler.invoke(controller, allowedArguments(handler));
            assertThat(result)
                    .as("route handler %s", handler.getName())
                    .isInstanceOf(org.springframework.http.ResponseEntity.class);
        }
    }

    private static Object[] allowedArguments(Method method) {
        Object[] args = new Object[method.getParameterCount()];
        Class<?>[] types = method.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            if (org.springframework.data.domain.Pageable.class.isAssignableFrom(types[i])) {
                args[i] = PageRequest.of(0, 20);
            } else if (types[i] == Long.class) {
                args[i] = 1L;
            } else if (types[i] == String.class) {
                args[i] = "search";
            }
        }
        return args;
    }

    private static boolean isMappedHandler(Method method) {
        return java.util.Arrays.stream(method.getDeclaredAnnotations())
                .anyMatch(annotation -> annotation.annotationType().getSimpleName().endsWith("Mapping"));
    }

    @Test
    @DisplayName("GET /v1/classes/{id} - 수업 단건 조회 시 200을 반환한다")
    void getClass_returns200() throws Exception {
        ClassResponse response = buildClassResponse(1L);
        given(queryService.getClass(1L)).willReturn(response);

        mockMvc.perform(get("/v1/classes/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.name").value("수학 기초반"));
    }

    @Test
    @DisplayName("GET /v1/classes/me - 현재 학생의 수업 목록 조회 시 200을 반환한다")
    void getClassesForCurrentStudent_returns200() throws Exception {
        UserContextHolder.setUserRole(Role.STUDENT);
        ClassResponse response = buildClassResponse(1L);
        PageResult<ClassResponse> page = SpringPaging.from(new PageImpl<>(List.of(response), PageRequest.of(0, 20), 1));

        given(queryService.getClassesForCurrentStudent(any())).willReturn(page);

        mockMvc.perform(get("/v1/classes/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(1))
                .andExpect(jsonPath("$.items[0].name").value("수학 기초반"));
    }

    @AfterEach
    void clearUserContext() {
        UserContextHolder.clear();
    }

    @Test
    @DisplayName("GET /v1/classes/{id} - 존재하지 않는 수업 조회 시 404를 반환한다")
    void getClass_notFound_returns404() throws Exception {
        given(queryService.getClass(999L)).willThrow(new BusinessException(ClassErrorCode.CLASS_NOT_FOUND, "Class not found with id: 999"));

        mockMvc.perform(get("/v1/classes/999"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("PATCH /v1/classes/{id} - 수업 수정 시 200을 반환한다")
    void updateClass_returns200() throws Exception {
        ClassResponse response = buildClassResponse(1L);
        given(commandService.updateClass(eq(1L), any(UpdateClassRequest.class))).willReturn(response);

        UpdateClassRequest request = new UpdateClassRequest(
                "변경된 이름", null, null, null);

        mockMvc.perform(patch("/v1/classes/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1));
    }

    @Test
    @DisplayName("DELETE /v1/classes/{id} - 수업 삭제 시 204를 반환한다")
    void deleteClass_returns204() throws Exception {
        doNothing().when(commandService).deleteClass(1L);

        mockMvc.perform(delete("/v1/classes/1"))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("DELETE /v1/classes/{id} - 존재하지 않는 수업 삭제 시 404를 반환한다")
    void deleteClass_notFound_returns404() throws Exception {
        doThrow(new BusinessException(ClassErrorCode.CLASS_NOT_FOUND, "Class not found with id: 999")).when(commandService).deleteClass(999L);

        mockMvc.perform(delete("/v1/classes/999"))
                .andExpect(status().isNotFound());
    }

    private ClassResponse buildClassResponse(Long id) {
        return new ClassResponse(
                id, "수학 기초반", 10L, "김강사",
                null, "설명",
                Instant.now(), Instant.now());
    }
}
