package com.lumie.classroom.adapter.in.web;

import com.lumie.common.adapter.paging.SpringPaging;

import com.lumie.common.auth.AuthorizationGuard;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.lumie.classroom.application.dto.ClassResponse;
import com.lumie.classroom.application.dto.CreateClassRequest;
import com.lumie.classroom.application.dto.UpdateClassRequest;
import com.lumie.classroom.application.service.ClassCommandService;
import com.lumie.classroom.application.service.ClassQueryService;
import com.lumie.common.api.AllowedSortFields;
import com.lumie.common.api.PageResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import com.lumie.common.paging.PageResult;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;


@RestController
@RequestMapping("/v1/classes")
@RequiredArgsConstructor
public class ClassController {

    private final ClassCommandService commandService;
    private final ClassQueryService queryService;

    @PostMapping
    @ApiResponse(responseCode = "201", description = "Created")
    public ResponseEntity<ClassResponse> createClass(
            @Valid @RequestBody CreateClassRequest request) {
        AuthorizationGuard.requireStaff();
        ClassResponse response = commandService.createClass(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    @AllowedSortFields({"createdAt", "name"})
    public ResponseEntity<PageResponse<ClassResponse>> listClasses(
            @RequestParam(required = false) Long teacherId,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        AuthorizationGuard.requireStaff();
        PageResult<ClassResponse> response = queryService.listClasses(teacherId, search, SpringPaging.from(pageable));
        return ResponseEntity.ok(PageResponse.from(response));
    }

    @GetMapping("/me")
    @AllowedSortFields({"createdAt", "name"})
    public ResponseEntity<PageResponse<ClassResponse>> getClassesForCurrentStudent(
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        PageResult<ClassResponse> response = queryService.getClassesForCurrentStudent(SpringPaging.from(pageable));
        return ResponseEntity.ok(PageResponse.from(response));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ClassResponse> getClass(@PathVariable Long id) {
        AuthorizationGuard.requireStaff();
        ClassResponse response = queryService.getClass(id);
        return ResponseEntity.ok(response);
    }

    @PatchMapping("/{id}")
    public ResponseEntity<ClassResponse> updateClass(
            @PathVariable Long id,
            @Valid @RequestBody UpdateClassRequest request) {
        AuthorizationGuard.requireStaff();
        ClassResponse response = commandService.updateClass(id, request);
        return ResponseEntity.ok(response);
    }

    @DeleteMapping("/{id}")
    @ApiResponse(responseCode = "204", description = "No Content")
    public ResponseEntity<Void> deleteClass(@PathVariable Long id) {
        AuthorizationGuard.requireStaff();
        commandService.deleteClass(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/teacher/{teacherId}")
    @AllowedSortFields({"createdAt", "name"})
    public ResponseEntity<PageResponse<ClassResponse>> getClassesByTeacher(
            @PathVariable Long teacherId,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        AuthorizationGuard.requireStaff();
        PageResult<ClassResponse> response = queryService.getClassesByTeacher(teacherId, SpringPaging.from(pageable));
        return ResponseEntity.ok(PageResponse.from(response));
    }

    @GetMapping("/student/{studentId}")
    @AllowedSortFields({"createdAt", "name"})
    public ResponseEntity<PageResponse<ClassResponse>> getClassesByStudent(
            @PathVariable Long studentId,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        AuthorizationGuard.requireStaff();
        PageResult<ClassResponse> response = queryService.getClassesByStudent(studentId, SpringPaging.from(pageable));
        return ResponseEntity.ok(PageResponse.from(response));
    }
}
