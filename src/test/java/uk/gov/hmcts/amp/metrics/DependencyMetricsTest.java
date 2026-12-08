package uk.gov.hmcts.amp.metrics;

import com.microsoft.kiota.ApiException;
import com.microsoft.kiota.ApiExceptionBuilder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.service.notify.NotificationClientException;

import java.net.SocketTimeoutException;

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

    @Test
    void outcome_should_use_the_status_notify_gave_and_treat_no_answer_as_an_error() {
        final NotificationClientException rateLimited = notifyRefused(429);
        final NotificationClientException notifyDown = notifyRefused(500);
        final NotificationClientException timedOut =
            new NotificationClientException(new SocketTimeoutException("Connect timed out"));

        assertThat(DependencyMetrics.outcome(wrapped(rateLimited))).isEqualTo("client_error");
        assertThat(DependencyMetrics.outcome(wrapped(notifyDown))).isEqualTo("server_error");
        assertThat(DependencyMetrics.outcome(wrapped(timedOut))).isEqualTo("error");
    }

    private static ResponseStatusException wrapped(final NotificationClientException cause) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not send the email.", cause);
    }

    private double timed(final String operation, final String outcome) {
        return registry.get(DependencyMetrics.CALLS).tag("system", "graph").tag("operation", operation)
            .tag("outcome", outcome).timer().count();
    }

    /** Notify's own constructor that carries a status is package-private. */
    private static NotificationClientException notifyRefused(final int status) {
        return new NotificationClientException("Notify answered " + status) {
            @Override
            public int getHttpResult() {
                return status;
            }
        };
    }
}
