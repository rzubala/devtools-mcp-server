package io.github.rzubala.devtools.mcp;

import java.util.function.Supplier;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import tools.jackson.databind.json.JsonMapper;

public final class ToolResults {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ToolResults() {
    }

    public static CallToolResult run(Supplier<?> action) {
        try {
            Object value = action.get();
            if (value instanceof CallToolResult result) {
                return result;
            }
            String text = value instanceof String s ? s : JSON.writeValueAsString(value);
            return CallToolResult.builder().addTextContent(text).build();
        } catch (ToolException e) {
            return error(e.getMessage());
        }
    }

    public static CallToolResult error(String message) {
        return CallToolResult.builder().isError(true).addTextContent(message).build();
    }
}
