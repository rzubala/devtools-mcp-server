package io.github.rzubala.devtools.mcp.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import io.github.rzubala.devtools.mcp.ToolException;

class PostgresTargetTest {

    @Test
    void parsesHostAndPort() {
        assertThat(PostgresTarget.fromJdbcUrl("jdbc:postgresql://db.internal:6543/app?ssl=true"))
                .isEqualTo(new PostgresTarget("db.internal", 6543));
    }

    @Test
    void defaultsPort() {
        assertThat(PostgresTarget.fromJdbcUrl("jdbc:postgresql://db.internal/app")).isEqualTo(new PostgresTarget("db.internal", 5432));
        assertThat(PostgresTarget.fromJdbcUrl("jdbc:postgresql://db.internal?x=1")).isEqualTo(new PostgresTarget("db.internal", 5432));
    }

    @Test
    void usesFirstHostOfList() {
        assertThat(PostgresTarget.fromJdbcUrl("jdbc:postgresql://a:1,b:2/app")).isEqualTo(new PostgresTarget("a", 1));
    }

    @Test
    void parsesIpv6() {
        assertThat(PostgresTarget.fromJdbcUrl("jdbc:postgresql://[::1]:5433/app")).isEqualTo(new PostgresTarget("::1", 5433));
    }

    @Test
    void defaultsToLocalhost() {
        assertThat(PostgresTarget.fromJdbcUrl("jdbc:postgresql:app")).isEqualTo(new PostgresTarget("localhost", 5432));
    }

    @Test
    void rejectsOtherDrivers() {
        assertThatThrownBy(() -> PostgresTarget.fromJdbcUrl("jdbc:mysql://x/y")).isInstanceOf(ToolException.class);
    }
}
