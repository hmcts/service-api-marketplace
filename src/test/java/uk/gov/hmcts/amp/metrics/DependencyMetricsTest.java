package uk.gov.hmcts.amp.metrics;

import com.microsoft.kiota.ApiException;
import com.microsoft.kiota.ApiExceptionBuilder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DependencyMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final DependencyMetrics metrics = new DependencyMetrics(registry);

    @Test
    void time_should_return_the_result_and_record_a_success() {
        assertThat(metrics.time("graph", "create_application", () -> "created")).isEqualTo("created");

        assertThat(timed("create_application", "success")).isEqualTo(1);
    }

    @Test
    void time_should_rethrow_and_record_the_status_graph_gave_rather_than_the_wrapping_one() {
        final ApiException refused = new ApiExceptionBuilder()
            .withMessage("Not a valid reference update.").withResponseStatusCode(400).build();
        final ResponseStatusException afterRetries =
            new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not register the application.", refused);

        assertThatThrownBy(() -> metrics.run("graph", "grant_role", () -> {
            throw afterRetries;
        })).isSameAs(afterRetries);

        assertThat(timed("grant_role", "client_error")).isEqualTo(1);
    }

    @Test
    void outcome_should_tell_not_found_server_errors_and_unknown_failures_apart() {
        assertThat(DependencyMetrics.outcome(new ResponseStatusException(HttpStatus.NOT_FOUND)))
            .isEqualTo("not_found");
        assertThat(DependencyMetrics.outcome(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE)))
            .isEqualTo("server_error");
        assertThat(DependencyMetrics.outcome(new IllegalStateException("timed out"))).isEqualTo("error");
    }

    private double timed(final String operation, final String outcome) {
        return registry.get(DependencyMetrics.CALLS).tag("system", "graph").tag("operation", operation)
            .tag("outcome", outcome).timer().count();
    }
}
