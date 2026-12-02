package uk.gov.hmcts.amp.audit;

import jakarta.annotation.Nonnull;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import uk.gov.hmcts.amp.metrics.ActionMetrics;
import uk.gov.hmcts.amp.services.SignedInCaller;

@Slf4j
@Component
@RequiredArgsConstructor
public class AuditInterceptor implements HandlerInterceptor {

    private final AuditWriter auditWriter;
    private final SignedInCaller caller;
    private final ActionMetrics actionMetrics;

    @Override
    public void afterCompletion(@Nonnull final HttpServletRequest request,
                                @Nonnull final HttpServletResponse response,
                                @Nonnull final Object handler,
                                final Exception ex) {
        if (handler instanceof HandlerMethod method && method.hasMethodAnnotation(LogAudit.class)) {
            final AuditAction action = method.getMethodAnnotation(LogAudit.class).action();
            try {
                final Object captured = request.getAttribute(AuditAspect.AUDIT_DETAILS_ATTRIBUTE);
                final AuditDetails details = captured instanceof AuditDetails auditDetails
                    ? auditDetails
                    : new AuditDetails(null, null, null);
                auditWriter.write(action, details, caller.objectIdOrNull(),
                    response.getStatus(), request.getMethod() + " "
                        + request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
            } catch (RuntimeException e) {
                log.error("Audit write failed for {}", action, e);
            }
            actionMetrics.record(action, response.getStatus());
        }
    }
}
