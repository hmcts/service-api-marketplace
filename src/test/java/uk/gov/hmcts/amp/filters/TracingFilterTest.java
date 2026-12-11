package uk.gov.hmcts.amp.filters;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

class TracingFilterTest {

    private static final String INBOUND_ID = "inbound.correlation_id-0123456789AB";

    private final TracingFilter filter = new TracingFilter();

    @Test
    void filtering_request_with_correlation_id_should_propagate_it_to_response() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.addHeader("X-Correlation-Id", INBOUND_ID);

        filter.doFilterInternal(request, response, (req, res) -> { });

        assertThat(response.getHeader("X-Correlation-Id")).isEqualTo(INBOUND_ID);
    }

    @Test
    void filtering_request_with_too_short_correlation_id_should_generate_a_uuid() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.addHeader("X-Correlation-Id", "too-short");

        filter.doFilterInternal(request, response, (req, res) -> { });

        String correlationId = response.getHeader("X-Correlation-Id");
        assertThat(correlationId).isNotNull();
        assertThatNoException().isThrownBy(() -> UUID.fromString(correlationId));
    }

    @Test
    void filtering_request_with_spaces_in_correlation_id_should_generate_a_uuid() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.addHeader("X-Correlation-Id", "has spaces but is long enough to pass");

        filter.doFilterInternal(request, response, (req, res) -> { });

        String correlationId = response.getHeader("X-Correlation-Id");
        assertThat(correlationId).isNotNull();
        assertThatNoException().isThrownBy(() -> UUID.fromString(correlationId));
    }

    @Test
    void filtering_request_without_correlation_id_should_generate_a_uuid() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, (req, res) -> { });

        String correlationId = response.getHeader("X-Correlation-Id");
        assertThat(correlationId).isNotNull();
        assertThatNoException().isThrownBy(() -> UUID.fromString(correlationId));
    }

    @Test
    void filtering_request_with_blank_correlation_id_should_generate_a_uuid() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.addHeader("X-Correlation-Id", "   ");

        filter.doFilterInternal(request, response, (req, res) -> { });

        String correlationId = response.getHeader("X-Correlation-Id");
        assertThat(correlationId).isNotNull();
        assertThatNoException().isThrownBy(() -> UUID.fromString(correlationId));
    }

    @Test
    void should_not_filter_root_path() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
        assertThat(filter.shouldNotFilter(request)).isTrue();
    }

    @Test
    void should_not_filter_health_endpoint() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/health");
        assertThat(filter.shouldNotFilter(request)).isTrue();
    }

    @Test
    void should_filter_api_endpoints() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/subscriptions");
        assertThat(filter.shouldNotFilter(request)).isFalse();
    }
}
