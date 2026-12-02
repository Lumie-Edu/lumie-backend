package com.lumie.app.assistant.semantic;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Infrastructure prerequisite only; does not duplicate a user acceptance scenario. */
@Tag("integration")
class SemanticApiInfrastructureTest extends SemanticApiTestBase {
    private final DataSource dataSource;

    @Autowired
    SemanticApiInfrastructureTest(DataSource dataSource) { this.dataSource = dataSource; }

    @Test void realApplicationStartsWithMigratedRestrictedPool() throws Exception {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT current_user,rolsuper,rolbypassrls FROM pg_roles WHERE rolname=current_user")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString(1)).isEqualTo("lumie_app");
            assertThat(rows.getBoolean(2)).isFalse();
            assertThat(rows.getBoolean(3)).isFalse();
        }
    }
}
