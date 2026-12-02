package uk.gov.hmcts.amp.audit;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.amp.entity.AuditEventEntity;
import uk.gov.hmcts.amp.filters.TracingFilter;
import uk.gov.hmcts.amp.repository.AuditEventRepository;
import uk.gov.hmcts.amp.services.ClockService;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** The row is the record; the AUDIT line is a 90-day copy for App Insights. Never throws. */
@Component
@RequiredArgsConstructor
public class AuditWriter {

    public static final String AUDIT_LOGGER = "AUDIT";

    private static final Logger AUDIT = LoggerFactory.getLogger(AUDIT_LOGGER);
    private static final Logger LOG = LoggerFactory.getLogger(AuditWriter.class);

    private final ClockService clockService;
    private final AuditEventRepository auditEvents;

    public void write(final AuditAction action, final AuditDetails details, final String actorOid,
                      final int status, final String endpoint) {
        final AuditEventEntity event = new AuditEventEntity();
        event.setOccurredAt(clockService.nowOffsetUTC());
        event.setAction(action.name());
        event.setOutcome(HttpStatusCode.valueOf(status).is2xxSuccessful() ? "SUCCESS" : "FAILURE");
        event.setStatus(status);
        event.setActorOid(details.actor() != null ? details.actor() : actorOid);
        event.setTarget(details.target());
        event.setEndpoint(endpoint);
        event.setApi(details.api());
        event.setCorrelationId(MDC.get(TracingFilter.MDC_CORRELATION_ID));

        boolean saved = false;
        try {
            auditEvents.save(event);
            saved = true;
        } catch (RuntimeException e) {
            LOG.error("Audit entry not saved to audit_event: {} {}", action, event.getTarget(), e);
        }
        try {
            logCopy(event, saved);
        } catch (RuntimeException e) {
            LOG.error("Audit log line not written for {}", action, e);
        }
    }

    private static void logCopy(final AuditEventEntity event, final boolean saved) {
        final Map<String, String> fields = new LinkedHashMap<>();
        fields.put("audit_action", event.getAction());
        fields.put("audit_target", event.getTarget());
        fields.put("audit_outcome", event.getOutcome());
        fields.put("audit_status", String.valueOf(event.getStatus()));
        fields.put("audit_actor_oid", event.getActorOid());
        fields.put("audit_endpoint", event.getEndpoint());
        fields.put("audit_api", event.getApi());
        fields.put("audit_occurred_at", event.getOccurredAt().toInstant().toString());
        // false: this line is the only copy.
        fields.put("audit_saved", String.valueOf(saved));
        fields.values().removeIf(Objects::isNull);

        // Fields go via MDC: the canonical logback.xml emits MDC as JSON but has no arguments provider.
        fields.forEach(MDC::put);
        try {
            final String what = event.getTarget() == null
                ? event.getAction()
                : event.getAction() + " " + event.getTarget();
            AUDIT.info("{} {}", what, event.getOutcome());
        } finally {
            fields.keySet().forEach(MDC::remove);
        }
    }
}
