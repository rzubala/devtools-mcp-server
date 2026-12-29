package io.github.rzubala.devtools.mcp.jira;

import io.github.rzubala.devtools.mcp.ToolException;

public class JiraException extends ToolException {

    public JiraException(String message) {
        super(message);
    }

    public JiraException(String message, Throwable cause) {
        super(message, cause);
    }
}
