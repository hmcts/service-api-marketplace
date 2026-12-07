package uk.gov.hmcts.amp.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.amp.audit.AuditAction;

/** Counts each audited action by outcome, so product use and failures can be charted and alerted on. */
@Component
@RequiredArgsConstructor
public class ActionMetrics {

    public static final String ACTIONS = "amp.actions";

    private final MeterRegistry registry;

    public void record(final AuditAction action, final int status) {
        registry.counter(ACTIONS, "action", action.name(), "outcome", outcome(status)).increment();
    }

    static String outcome(final int status) {
        if (status >= 200 && status < 300) {
            return "success";
        }
        return status >= 400 && status < 500 ? "client_error" : "server_error";
    }
}
