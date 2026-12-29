# devtools-mcp-server

An [MCP](https://modelcontextprotocol.io) server built with [Spring AI](https://docs.spring.io/spring-ai/reference/api/mcp/mcp-server-boot-starter-docs.html)
that gives an AI assistant (Claude Code, Claude Desktop, any MCP client) a few practical developer tools:

| Tool | What it does |
| --- | --- |
| `check_connectivity` | Checks that the PostgreSQL host is reachable (e.g. VPN connected) and the credentials work |
| `query_database` | Runs one **read-only** SQL statement and returns columns + rows as JSON |
| `describe_schema` | Lists tables/views, or shows a table's columns, constraints and indexes |
| `get_jira_issue` | Reads a Jira Cloud issue (fields, description, links, sub-tasks, attachments, comments) as Markdown |
| `get_jira_attachment` | Returns an attachment: images inline, text files as text, everything else saved to disk |

Stack: Java 21, Spring Boot 4.2, Spring AI 2.1 (`spring-ai-starter-mcp-server`, STDIO transport, `@McpTool` annotations).

## Build

```bash
./mvnw verify          # tests; the database tests use Testcontainers and are skipped without Docker
./mvnw -DskipTests package
```

The runnable jar is `target/devtools-mcp-server.jar`.

## Configuration

All settings, including credentials, come from environment variables. Nothing secret lives in the repository.

| Variable | Required | Default | Description |
| --- | --- | --- | --- |
| `DB_URL` | for DB tools | | JDBC URL, e.g. `jdbc:postgresql://db.internal:5432/app` |
| `DB_USER`, `DB_PASSWORD` | for DB tools | | Database credentials (use a read-only role) |
| `DB_CONNECT_TIMEOUT` | | `5s` | TCP/login timeout |
| `DB_STATEMENT_TIMEOUT` | | `30s` | Server-side `statement_timeout` |
| `DB_MAX_ROWS` | | `200` | Hard cap on returned rows |
| `DB_MAX_CELL_LENGTH` | | `2000` | Longer values are truncated |
| `JIRA_BASE_URL` | for Jira tools | | e.g. `https://your-domain.atlassian.net` |
| `JIRA_EMAIL`, `JIRA_API_TOKEN` | for Jira tools | | [Atlassian API token](https://id.atlassian.com/manage-profile/security/api-tokens) |
| `JIRA_DOWNLOAD_DIR` | | `$TMPDIR/devtools-mcp-server/jira` | Where non-inline attachments are saved |
| `JIRA_MAX_COMMENTS` | | `200` | Maximum comments rendered per issue |
| `DEVTOOLS_MCP_LOG_FILE` | | `$TMPDIR/devtools-mcp-server.log` | Log file (stdout is reserved for the MCP protocol) |

Either group can be left unset; its tools then answer with a "not configured" message.

### Keeping credentials out of client config

`bin/devtools-mcp-server` loads `~/.config/devtools-mcp-server/env` (or `$DEVTOOLS_MCP_ENV_FILE`) before starting the jar,
so secrets don't have to be written into the MCP client's config file:

```bash
mkdir -p ~/.config/devtools-mcp-server
cp .env.example ~/.config/devtools-mcp-server/env
chmod 600 ~/.config/devtools-mcp-server/env
$EDITOR ~/.config/devtools-mcp-server/env
```

## Use with Claude Code

```bash
claude mcp add devtools -s user -- /absolute/path/to/devtools-mcp-server/bin/devtools-mcp-server
```

Alternatively pass variables explicitly (they are then stored in Claude Code's config):

```bash
claude mcp add devtools -s user \
  -e DB_URL=jdbc:postgresql://db.internal:5432/app -e DB_USER=readonly -e DB_PASSWORD=... \
  -- java -jar /absolute/path/to/target/devtools-mcp-server.jar
```

For a project-scoped `.mcp.json`, reference variables from your shell instead of literal values:

```json
{
  "mcpServers": {
    "devtools": {
      "command": "java",
      "args": ["-jar", "/absolute/path/to/target/devtools-mcp-server.jar"],
      "env": {
        "DB_URL": "${DB_URL}", "DB_USER": "${DB_USER}", "DB_PASSWORD": "${DB_PASSWORD}",
        "JIRA_BASE_URL": "${JIRA_BASE_URL}", "JIRA_EMAIL": "${JIRA_EMAIL}", "JIRA_API_TOKEN": "${JIRA_API_TOKEN}"
      }
    }
  }
}
```

Then ask things like *"check the database connection"*, *"what errors were logged for order 123 yesterday?"* or
*"summarise https://your-domain.atlassian.net/browse/ABC-123 and look at its screenshots"*.

## Safety model for `query_database`

Defence in depth, strongest first:

1. **Use a read-only database role.** This is the real guarantee:
   ```sql
   create role mcp_readonly login password '...';
   grant connect on database app to mcp_readonly;
   grant usage on schema public to mcp_readonly;
   grant select on all tables in schema public to mcp_readonly;
   alter default privileges in schema public grant select on tables to mcp_readonly;
   ```
2. Every session is opened with `default_transaction_read_only=on`, `readOnly=true` and is rolled back after each call,
   so writes hidden in CTEs (`with d as (delete ...) select ...`) fail with SQLState `25006`.
3. `statement_timeout`, a row cap and a per-value length cap keep results small.
4. Only a single `SELECT` / `WITH` / `EXPLAIN` / `SHOW` / `TABLE` / `VALUES` statement is accepted.

Query results are sent to the AI model, so only connect databases whose data you are allowed to share with it.

## Notes

- Jira support targets **Jira Cloud** (REST API v3, Atlassian Document Format rendered to Markdown).
- STDIO servers must never write to stdout; logging goes to a file only (`logback-spring.xml`).
- Logs: `tail -f "${TMPDIR:-/tmp}/devtools-mcp-server.log"`.
