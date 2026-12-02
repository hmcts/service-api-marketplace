package uk.gov.hmcts.amp.audit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.amp.entity.AuditEventEntity;
import uk.gov.hmcts.amp.filters.TracingFilter;
import uk.gov.hmcts.amp.repository.AuditEventRepository;
import uk.gov.hmcts.amp.services.ClockService;

/** Saves the audit_event row. Never throws. */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditWriter {

    public static final String NOT_SAVED = "Audit entry not saved";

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

        try {
            auditEvents.save(event);
        } catch (RuntimeException e) {
            // This line is then the only copy of the entry.
            log.error("{}: occurred_at={} action={} outcome={} status={} actor_oid={} target={} endpoint={} api={}",
                NOT_SAVED, event.getOccurredAt().toInstant(), event.getAction(), event.getOutcome(),
                event.getStatus(), event.getActorOid(), event.getTarget(), event.getEndpoint(), event.getApi(), e);
        }
    }
}
