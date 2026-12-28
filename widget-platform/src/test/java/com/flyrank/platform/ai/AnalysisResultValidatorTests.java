package com.flyrank.platform.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import com.flyrank.platform.ai.analysis.AnalysisResultValidator;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class AnalysisResultValidatorTests {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AnalysisResultValidator validator = new AnalysisResultValidator();

    @Test
    void normalizesUnicodeWhitespaceAndStoresPlainText() {
        ObjectNode result = objectMapper.createObjectNode();
        result.put("category", "  Sales  ");
        result.put("intent", "  Purchase   enquiry ");
        result.put("summary", "  Cafe\u0301  customer  ");
        result.put("priority", "high");

        var normalized = validator.validate(result);

        assertThat(normalized.get("category").asString()).isEqualTo("Sales");
        assertThat(normalized.get("intent").asString()).isEqualTo("Purchase enquiry");
        assertThat(normalized.get("summary").asString()).isEqualTo("Caf\u00e9 customer");
        assertThat(normalized.get("priority").asString()).isEqualTo("HIGH");
    }

    @Test
    void rejectsControlCharactersAndHtmlMarkup() {
        ObjectNode control = objectMapper.createObjectNode();
        control.put("category", "Sales");
        control.put("intent", "Purchase");
        control.put("summary", "Hello\u0000customer");
        control.put("priority", "LOW");

        assertThatThrownBy(() -> validator.validate(control))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("control");

        ObjectNode html = objectMapper.createObjectNode();
        html.put("category", "Sales");
        html.put("intent", "Purchase");
        html.put("summary", "Hello <script>alert(1)</script>");
        html.put("priority", "LOW");

        assertThatThrownBy(() -> validator.validate(html))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("HTML");
    }

    @Test
    void rejectsOverlongNormalizedValues() {
        ObjectNode result = objectMapper.createObjectNode();
        result.put("category", "S".repeat(81));
        result.put("intent", "Purchase");
        result.put("summary", "Customer enquiry");
        result.put("priority", "MEDIUM");

        assertThatThrownBy(() -> validator.validate(result))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("too long");
    }
}
