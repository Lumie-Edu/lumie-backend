package com.lumie.ai.application.dto.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Explicit v1 model projection, separate from the persistent server state during rolling release. */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record LegacyAssistantModelContext(
        String lastOperation,String selectedStudentName,String selectedExamName,
        String selectedAssignmentName,String selectedClassName,String selectionTarget,
        Filters filters,List<Candidate> candidates,Integer nextPage,String scope) {
    public LegacyAssistantModelContext { if (candidates!=null) candidates=List.copyOf(candidates); }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Filters(Integer page,Integer scoreBelow,String classNames) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Candidate(String handle,String name,String category,String className,List<String> classNames) {
        public Candidate { if (classNames!=null) classNames=List.copyOf(classNames); }
    }
}
