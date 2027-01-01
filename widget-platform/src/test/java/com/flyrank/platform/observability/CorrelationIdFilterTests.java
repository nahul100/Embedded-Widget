package com.flyrank.platform.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import jakarta.servlet.ServletException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@Tag("unit")
class CorrelationIdFilterTests {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void acceptsAValidIncomingIdAndAddsItToMdcAndResponse() throws Exception {
        String id = "trace-42.a_b";
        var request = request(id);
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (servletRequest, servletResponse) ->
                assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isEqualTo(id));

        assertThat(response.getHeader(CorrelationIdFilter.HEADER_NAME)).isEqualTo(id);
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void replacesMissingAndInvalidIdsWithUniqueUuids() throws Exception {
        var missingResponse = invoke(request(null));
        var invalidResponse = invoke(request("bad id\r\nx-forwarded-for:evil"));
        String missingId = missingResponse.getHeader(CorrelationIdFilter.HEADER_NAME);
        String invalidId = invalidResponse.getHeader(CorrelationIdFilter.HEADER_NAME);

        assertThat(UUID.fromString(missingId)).isNotNull();
        assertThat(UUID.fromString(invalidId)).isNotNull();
        assertThat(invalidId).isNotEqualTo(missingId);
    }

    @Test
    void reusesOneValidIdAcrossRepeatedDispatches() throws Exception {
        String id = "same-request-id";
        var request = request(id);
        var firstResponse = invoke(request);
        var secondResponse = invoke(request);

        assertThat(firstResponse.getHeader(CorrelationIdFilter.HEADER_NAME)).isEqualTo(id);
        assertThat(secondResponse.getHeader(CorrelationIdFilter.HEADER_NAME)).isEqualTo(id);
    }

    @Test
    void clearsMdcWhenTheRequestChainThrows() {
        var request = request("valid-request-id");
        var response = new MockHttpServletResponse();

        assertThatThrownBy(() -> filter.doFilter(request, response, (servletRequest, servletResponse) -> {
            assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isEqualTo("valid-request-id");
            throw new ServletException("expected test failure");
        })).isInstanceOf(ServletException.class);

        assertThat(response.getHeader(CorrelationIdFilter.HEADER_NAME)).isEqualTo("valid-request-id");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    private MockHttpServletResponse invoke(MockHttpServletRequest request) throws Exception {
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (servletRequest, servletResponse) -> {
        });
        return response;
    }

    private MockHttpServletRequest request(String correlationId) {
        var request = new MockHttpServletRequest();
        if (correlationId != null) {
            request.addHeader(CorrelationIdFilter.HEADER_NAME, correlationId);
        }
        return request;
    }
}
