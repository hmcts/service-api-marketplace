package uk.gov.hmcts.amp.metrics;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import uk.gov.hmcts.amp.audit.AuditAction;

import static org.assertj.core.api.Assertions.assertThat;

class ActionMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ActionMetrics metrics = new ActionMetrics(registry);

    @ParameterizedTest
    @CsvSource({"200, success", "201, success", "204, success", "400, client_error", "404, client_error",
        "409, client_error", "500, server_error", "502, server_error", "0, server_error", "1000, server_error"})
    void record_should_count_the_action_under_its_outcome(final int status, final String outcome) {
        metrics.record(AuditAction.CONSUMER_APPLICATION_CREATED, status);

        assertThat(registry.get(ActionMetrics.ACTIONS)
            .tag("action", "CONSUMER_APPLICATION_CREATED")
            .tag("outcome", outcome)
            .counter().count()).isEqualTo(1);
    }
}
