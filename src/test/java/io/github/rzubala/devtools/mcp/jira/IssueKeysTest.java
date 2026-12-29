package io.github.rzubala.devtools.mcp.jira;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class IssueKeysTest {

    @ParameterizedTest
    @CsvSource({
            "ABC-123, ABC-123",
            "abc-7, ABC-7",
            "' PROJ_2-42 ', PROJ_2-42",
            "https://example.atlassian.net/browse/ABC-123, ABC-123",
            "https://example.atlassian.net/jira/browse/ABC-123, ABC-123",
            "https://example.atlassian.net/jira/software/projects/ABC/boards/1?selectedIssue=ABC-99, ABC-99",
            "https://example.atlassian.net/browse/ABC-123?focusedCommentId=10001, ABC-123"
    })
    void extractsKey(String input, String expected) {
        assertThat(IssueKeys.extract(input)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "hello", "https://example.atlassian.net/jira/your-work"})
    void rejectsInputWithoutKey(String input) {
        assertThatThrownBy(() -> IssueKeys.extract(input)).isInstanceOf(JiraException.class);
    }
}
