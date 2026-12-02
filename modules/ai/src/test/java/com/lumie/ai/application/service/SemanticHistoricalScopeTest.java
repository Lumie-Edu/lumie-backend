package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SemanticHistoricalScopeTest {
    private record Case(AccessScope current,AccessScope previous,boolean allowed) {}
    private static AccessScope scope(long tenant,long actor,String role,List<Long> classes,List<Long> students) {
        return new AccessScope(tenant,actor,role,classes,students,true);
    }
    static Stream<Case> cases() {
        var teacher=scope(7,41,"INSTRUCTOR",List.of(21L),List.of(111L));
        var owner=scope(7,41,"OWNER",List.of(),List.of());
        return Stream.of(
            new Case(scope(8,41,"OWNER",List.of(),List.of()),owner,false),
            new Case(scope(7,42,"OWNER",List.of(),List.of()),owner,false),
            new Case(owner,teacher,true),
            new Case(scope(7,41,"MANAGER",List.of(),List.of()),teacher,true),
            new Case(teacher,teacher,true),
            new Case(teacher,owner,false),
            new Case(teacher,scope(7,41,"MANAGER",List.of(),List.of()),false),
            new Case(scope(7,41,"STUDENT",List.of(21L),List.of(111L)),teacher,false),
            new Case(scope(7,41,"INSTRUCTOR",List.of(),List.of(111L)),teacher,false),
            new Case(scope(7,41,"INSTRUCTOR",List.of(21L),List.of()),teacher,false),
            new Case(scope(7,41,"INSTRUCTOR",List.of(21L,22L),List.of(111L,112L)),teacher,true)
        );
    }
    @ParameterizedTest @MethodSource("cases")
    void historicalAuthorityRequiresTheSameTenantActorAndCurrentCohortCoverage(Case example) {
        assertThat(example.current().covers(example.previous())).isEqualTo(example.allowed());
    }
}
