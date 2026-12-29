package io.github.rzubala.devtools.mcp.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.github.rzubala.devtools.mcp.ToolException;

class SqlGuardTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "select 1",
            "  SELECT * FROM t;  ",
            "with x as (select 1) select * from x",
            "explain select 1",
            "show search_path",
            "table t",
            "values (1), (2)",
            "-- comment\nselect 1",
            "/* a /* nested */ comment */ select 1",
            "select ';' as semi",
            "select $$a;b$$, $tag$x;y$tag$",
            "select \"weird;name\" from t",
            "(select 1)"
    })
    void acceptsReadOnlyStatements(String sql) {
        assertThat(SqlGuard.validate(sql)).doesNotEndWith(";");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "delete from t",
            "update t set a = 1",
            "insert into t values (1)",
            "drop table t",
            "truncate t",
            "select 1; delete from t",
            "select 1; select 2",
            "copy t to '/tmp/x'",
            "set role postgres",
            "-- select\ndelete from t",
            "call p()"
    })
    void rejectsOtherStatements(String sql) {
        assertThatThrownBy(() -> SqlGuard.validate(sql)).isInstanceOf(ToolException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", ";", "-- only a comment"})
    void rejectsEmpty(String sql) {
        assertThatThrownBy(() -> SqlGuard.validate(sql)).isInstanceOf(ToolException.class).hasMessageContaining("empty");
    }
}
