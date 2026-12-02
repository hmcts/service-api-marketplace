package uk.gov.hmcts.amp.audit;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import uk.gov.hmcts.amp.entity.AuditEventEntity;
import uk.gov.hmcts.amp.filters.TracingFilter;
import uk.gov.hmcts.amp.repository.AuditEventRepository;
import uk.gov.hmcts.amp.metrics.ActionMetrics;
import uk.gov.hmcts.amp.services.ClockService;
import uk.gov.hmcts.amp.services.SignedInCaller;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditInterceptorTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-11-18T10:15:02Z");
    private static final String ACTOR_OID = "9b1c4e2a-0000-0000-0000-000000000001";
    private static final String SIGNED_IN_OID = "aaaaaaaa-0000-0000-0000-000000000002";

    @Mock
    private SignedInCaller caller;

    @Mock
    private AuditEventRepository auditEvents;

    @Spy
    private ClockService clockService = new ClockService(Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private AuditInterceptor interceptor;

    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/apim/subscription-keys");
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final Logger writerLogger = (Logger) LoggerFactory.getLogger(AuditWriter.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void captureWriterLog() {
        interceptor = new AuditInterceptor(new AuditWriter(clockService, auditEvents), caller,
            new ActionMetrics(registry));
        appender.start();
        writerLogger.addAppender(appender);
    }

    @AfterEach
    void stopCapturing() {
        writerLogger.detachAppender(appender);
    }

    @Test
    void afterCompletion_should_save_the_entry_as_an_audit_event_row() throws Exception {
        when(caller.objectIdOrNull()).thenReturn(ACTOR_OID);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/apim/subscription-keys");
        request.setAttribute(AuditAspect.AUDIT_DETAILS_ATTRIBUTE,
            new AuditDetails(null, "amp-user003-acme-case-viewer-slc", "slc"));
        response.setStatus(201);
        MDC.put(TracingFilter.MDC_CORRELATION_ID, "c0ffee12-0000-0000-0000-000000000009");
        try {
            interceptor.afterCompletion(request, response, handler("audited"), null);
        } finally {
            MDC.remove(TracingFilter.MDC_CORRELATION_ID);
        }

        assertThat(savedRow()).satisfies(row -> {
            assertThat(row.getOccurredAt().toInstant()).isEqualTo(FIXED_NOW);
            assertThat(row.getAction()).isEqualTo("CONSUMER_SUBSCRIPTION_KEY_CREATED");
            assertThat(row.getOutcome()).isEqualTo("SUCCESS");
            assertThat(row.getStatus()).isEqualTo(201);
            assertThat(row.getActorOid()).isEqualTo(ACTOR_OID);
            assertThat(row.getTarget()).isEqualTo("amp-user003-acme-case-viewer-slc");
            assertThat(row.getEndpoint()).isEqualTo("POST /apim/subscription-keys");
            assertThat(row.getApi()).isEqualTo("slc");
            assertThat(row.getCorrelationId()).isEqualTo("c0ffee12-0000-0000-0000-000000000009");
        });
        assertThat(appender.list).isEmpty();
    }

    @Test
    void afterCompletion_should_log_the_whole_entry_as_an_error_whenTheRowCannotBeSaved() throws Exception {
        when(caller.objectIdOrNull()).thenReturn(ACTOR_OID);
        when(auditEvents.save(any())).thenThrow(new IllegalStateException("database unavailable"));
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/apim/subscription-keys");
        request.setAttribute(AuditAspect.AUDIT_DETAILS_ATTRIBUTE,
            new AuditDetails(null, "amp-user003-acme-case-viewer-slc", "slc"));
        response.setStatus(201);
        final HandlerMethod audited = handler("audited");

        assertThatNoException().isThrownBy(() -> interceptor.afterCompletion(request, response, audited, null));

        assertThat(appender.list).singleElement().satisfies(line -> {
            assertThat(line.getLevel()).isEqualTo(Level.ERROR);
            assertThat(line.getFormattedMessage())
                .startsWith(AuditWriter.NOT_SAVED)
                .contains("action=CONSUMER_SUBSCRIPTION_KEY_CREATED",
                    "outcome=SUCCESS", "status=201", "actor_oid=" + ACTOR_OID,
                    "target=amp-user003-acme-case-viewer-slc", "endpoint=POST /apim/subscription-keys", "api=slc");
        });
    }

    @Test
    void afterCompletion_should_prefer_the_captured_actor_whenTheEndpointNamesOne() throws Exception {
        when(caller.objectIdOrNull()).thenReturn(ACTOR_OID);
        request.setAttribute(AuditAspect.AUDIT_DETAILS_ATTRIBUTE, new AuditDetails(SIGNED_IN_OID, null, null));

        interceptor.afterCompletion(request, response, handler("audited"), null);

        assertThat(savedRow().getActorOid()).isEqualTo(SIGNED_IN_OID);
    }

    @Test
    void afterCompletion_should_save_a_failure_row_without_missing_fields_whenTheControllerMethodNeverRan()
        throws Exception {
        response.setStatus(400);

        interceptor.afterCompletion(request, response, handler("audited"), null);

        assertThat(savedRow()).satisfies(row -> {
            assertThat(row.getOutcome()).isEqualTo("FAILURE");
            assertThat(row.getStatus()).isEqualTo(400);
            assertThat(row.getTarget()).isNull();
            assertThat(row.getApi()).isNull();
            assertThat(row.getActorOid()).isNull();
        });
    }

    @Test
    void afterCompletion_should_not_save_a_row_whenTheHandlerIsNotAudited() throws Exception {
        interceptor.afterCompletion(request, response, handler("notAudited"), null);

        verify(auditEvents, never()).save(any());
        assertThat(registry.find(ActionMetrics.ACTIONS).counters()).isEmpty();
    }

    @Test
    void afterCompletion_should_count_the_action_by_outcome() throws Exception {
        response.setStatus(502);

        interceptor.afterCompletion(request, response, handler("audited"), null);

        assertThat(registry.get(ActionMetrics.ACTIONS)
            .tag("action", "CONSUMER_SUBSCRIPTION_KEY_CREATED")
            .tag("outcome", "server_error")
            .counter().count()).isEqualTo(1);
    }

    @Test
    void afterCompletion_should_still_count_the_action_whenTheAuditWriteFails() throws Exception {
        doThrow(new IllegalStateException("clock unavailable")).when(clockService).nowOffsetUTC();

        interceptor.afterCompletion(request, response, handler("audited"), null);

        assertThat(registry.get(ActionMetrics.ACTIONS).counter().count()).isEqualTo(1);
    }

    @Test
    void afterCompletion_should_still_log_the_entry_whenBuildingTheRowFails() throws Exception {
        doThrow(new IllegalStateException("clock unavailable")).when(clockService).nowOffsetUTC();
        final HandlerMethod audited = handler("audited");

        assertThatNoException().isThrownBy(() -> interceptor.afterCompletion(request, response, audited, null));

        verify(auditEvents, never()).save(any());
        assertThat(appender.list).singleElement().satisfies(line -> assertThat(line.getFormattedMessage())
            .startsWith(AuditWriter.NOT_SAVED)
            .contains("action=CONSUMER_SUBSCRIPTION_KEY_CREATED"));
    }

    @Test
    void afterCompletion_should_save_a_failure_row_whenTheStatusIsOutOfRange() throws Exception {
        response.setStatus(0);

        interceptor.afterCompletion(request, response, handler("audited"), null);

        assertThat(savedRow()).satisfies(row -> {
            assertThat(row.getOutcome()).isEqualTo("FAILURE");
            assertThat(row.getStatus()).isZero();
        });
    }

    private AuditEventEntity savedRow() {
        final ArgumentCaptor<AuditEventEntity> saved = ArgumentCaptor.forClass(AuditEventEntity.class);
        verify(auditEvents).save(saved.capture());
        return saved.getValue();
    }

    private static HandlerMethod handler(final String methodName) throws NoSuchMethodException {
        return new HandlerMethod(new AuditedEndpoints(), AuditedEndpoints.class.getMethod(methodName));
    }

    static class AuditedEndpoints {

        @LogAudit(action = AuditAction.CONSUMER_SUBSCRIPTION_KEY_CREATED)
        public void audited() {
            // Only the annotation matters: the interceptor reads it from the handler method.
        }

        public void notAudited() {
            // Only the missing annotation matters: the interceptor must ignore this handler.
        }
    }
}
