package com.autotrade.analyst;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.json.JsonParserFactory;

class PrettyJsonTests {

    @Test
    void indentedJsonParsesBackToTheSameData() {
        Map<String, Object> data = ReportService.obj("a", 1, "s", "含 \"引號\"、逗號, 冒號: 與 {括號} \\ 反斜線",
                "list", List.of(1, 2.5, ReportService.obj("x", true)), "empty", List.of(), "obj", Map.of(), "n", null);
        String pretty = ReportService.prettyJson(data);
        assertThat(pretty).contains("\n  \"list\": [\n");
        assertThat(pretty.lines().mapToInt(String::length).max().orElse(0)).isLessThan(120);
        Map<String, Object> back = JsonParserFactory.getJsonParser().parseMap(pretty);
        assertThat(back.get("s")).isEqualTo(data.get("s"));
        assertThat(back.get("list")).asList().hasSize(3);
        assertThat(back.get("empty")).asList().isEmpty();
        assertThat(back).containsKey("n");
    }
}
