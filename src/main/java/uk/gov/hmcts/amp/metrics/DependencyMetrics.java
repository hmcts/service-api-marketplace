package uk.gov.hmcts.amp.metrics;

import com.azure.core.management.exception.ManagementException;
import com.microsoft.kiota.ApiException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.service.notify.NotificationClientException;

import java.util.function.Supplier;

/** Times each step of a call to Graph, APIM or GOV.UK Notify, by outcome, so a failing step shows up by name. */
@Component
@RequiredArgsConstructor
public class DependencyMetrics {

    public static final String CALLS = "amp.dependency.calls";
    public static final String GRAPH = "graph";
    public static final String APIM = "apim";
    public static final String GOV_NOTIFY = "notify";

    private static final String ERROR = "error";

    private static final int NOT_FOUND = 404;
    private static final int CLIENT_ERROR = 400;
    private static final int SERVER_ERROR = 500;

    private final MeterRegistry registry;

    public <T> T time(final String system, final String operation, final Supplier<T> call) {
        final Timer.Sample sample = Timer.start(registry);
        String outcome = ERROR;
        try {
            final T result = call.get();
            outcome = "success";
            return result;
        } catch (final RuntimeException e) {
            outcome = outcome(e);
            throw e;
        } finally {
            sample.stop(registry.timer(CALLS, "system", system, "operation", operation, "outcome", outcome));
        }
    }

    public void run(final String system, final String operation, final Runnable call) {
        time(system, operation, () -> {
            call.run();
            return null;
        });
    }

    static String outcome(final Throwable failure) {
        final Integer status = statusOf(failure);
        if (status == null) {
            return ERROR;
        }
        if (status == NOT_FOUND) {
            return "not_found";
        }
        if (status >= SERVER_ERROR) {
            return "server_error";
        }
        return status >= CLIENT_ERROR ? "client_error" : ERROR;
    }

    /** The status from Graph, Azure or Notify where there is one, rather than the 502 our exception wraps it in. */
    private static Integer statusOf(final Throwable failure) {
        Integer status = null;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ManagementException azure && azure.getResponse() != null) {
                return azure.getResponse().getStatusCode();
            }
            if (cause instanceof ApiException graph) {
                return graph.getResponseStatusCode();
            }
            if (cause instanceof NotificationClientException notify) {
                // 0 when Notify was not reached at all, such as a timeout: an error, not a status.
                return notify.getHttpResult() > 0 ? notify.getHttpResult() : null;
            }
            if (cause instanceof ResponseStatusException ours) {
                status = ours.getStatusCode().value();
            }
        }
        return status;
    }
}
