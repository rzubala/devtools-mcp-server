package io.github.rzubala.devtools.mcp.jira;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AdfRendererTest {

    private final JsonMapper json = JsonMapper.builder().build();

    private String render(String adf) {
        JsonNode node = json.readTree(adf);
        return AdfRenderer.render(node);
    }

    @Test
    void rendersParagraphsAndMarks() {
        String md = render("""
                {"type":"doc","version":1,"content":[
                  {"type":"heading","attrs":{"level":2},"content":[{"type":"text","text":"Steps"}]},
                  {"type":"paragraph","content":[
                    {"type":"text","text":"Run "},
                    {"type":"text","text":"make up","marks":[{"type":"code"}]},
                    {"type":"text","text":" and see "},
                    {"type":"text","text":"docs","marks":[{"type":"link","attrs":{"href":"https://example.com"}}]},
                    {"type":"hardBreak"},
                    {"type":"mention","attrs":{"id":"1","text":"@Jane"}},
                    {"type":"text","text":" "},
                    {"type":"text","text":"bold","marks":[{"type":"strong"}]}
                  ]}
                ]}
                """);
        assertThat(md).isEqualTo("## Steps\n\nRun `make up` and see [docs](https://example.com)\n@Jane **bold**");
    }

    @Test
    void rendersNestedLists() {
        String md = render("""
                {"type":"doc","content":[
                  {"type":"orderedList","content":[
                    {"type":"listItem","content":[
                      {"type":"paragraph","content":[{"type":"text","text":"first"}]},
                      {"type":"bulletList","content":[
                        {"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"nested"}]}]}
                      ]}
                    ]},
                    {"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"second"}]}]}
                  ]}
                ]}
                """);
        assertThat(md).isEqualTo("1. first\n   - nested\n2. second");
    }

    @Test
    void rendersTableCodeAndMedia() {
        String md = render("""
                {"type":"doc","content":[
                  {"type":"table","content":[
                    {"type":"tableRow","content":[
                      {"type":"tableHeader","content":[{"type":"paragraph","content":[{"type":"text","text":"Name"}]}]},
                      {"type":"tableHeader","content":[{"type":"paragraph","content":[{"type":"text","text":"Value"}]}]}
                    ]},
                    {"type":"tableRow","content":[
                      {"type":"tableCell","content":[{"type":"paragraph","content":[{"type":"text","text":"a|b"}]}]},
                      {"type":"tableCell","content":[{"type":"paragraph","content":[{"type":"text","text":"1"}]}]}
                    ]}
                  ]},
                  {"type":"codeBlock","attrs":{"language":"sql"},"content":[{"type":"text","text":"select 1;"}]},
                  {"type":"mediaSingle","content":[{"type":"media","attrs":{"id":"abc","type":"file","alt":"screen.png"}}]}
                ]}
                """);
        assertThat(md).isEqualTo("| Name | Value |\n| --- | --- |\n| a\\|b | 1 |\n\n```sql\nselect 1;\n```\n\n[attachment: screen.png]");
    }

    @Test
    void passesThroughPlainText() {
        assertThat(render("\"  plain text  \"")).isEqualTo("plain text");
        assertThat(render("null")).isEmpty();
    }
}
