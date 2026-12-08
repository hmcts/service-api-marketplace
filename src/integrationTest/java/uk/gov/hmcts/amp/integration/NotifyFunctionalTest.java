package uk.gov.hmcts.amp.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import uk.gov.hmcts.amp.domain.CallVolume;
import uk.gov.hmcts.amp.domain.DataCombined;
import uk.gov.hmcts.amp.domain.DataRecipient;
import uk.gov.hmcts.amp.domain.Decision;
import uk.gov.hmcts.amp.domain.OrganisationType;
import uk.gov.hmcts.amp.notify.templates.ProductionRequestConsumerEmail;
import uk.gov.hmcts.amp.notify.templates.ProductionRequestDecisionEmail;
import uk.gov.hmcts.amp.notify.templates.ProductionRequestPanelEmail;
import uk.gov.hmcts.amp.notify.templates.ProductionRequestMarketplaceEmail;
import uk.gov.hmcts.amp.services.NotifyService;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Sends a real email through GOV.UK Notify, which is the only way to see that the template
 * accepts our personalisation: the integration test proves what goes on the wire, not that
 * Notify is happy with it.
 *
 * <p>Runs only when NOTIFY_API_KEY is set, so it stays out of CI and ordinary local runs.
 *
 * <p>Only NOTIFY_API_KEY comes from the environment; the context is built from application.yaml,
 * so the base url is the same default the service uses. Without a key NotifyService answers 503
 * rather than quietly sending nothing.
 *
 */
@EnabledIfEnvironmentVariable(named = "NOTIFY_API_KEY", matches = ".+")
@SpringBootTest
@ContextConfiguration(initializers = TestContainersInitialise.class)
class NotifyFunctionalTest {

    private static final String TEST_EMAIL = "colin.greenwood@hmcts.net";

    @Autowired
    private NotifyService notifyService;

    @Test
    void notify_should_send_email_to_requestor() {
        ProductionRequestConsumerEmail template = new ProductionRequestConsumerEmail(
            TEST_EMAIL, "Functional Test",
            "Case Viewer",
            List.of("Scheduling and Listing Court Schedule", "Refdata Court Hearing Courthouses"),
            "AMP-FUNCTEST"
        );
        assertThatCode(() -> notifyService.send(template)).doesNotThrowAnyException();
    }

    @Test
    void notify_should_send_email_to_reviewers() {
        ProductionRequestPanelEmail template = new ProductionRequestPanelEmail(
            TEST_EMAIL,
            "Case Viewer",
            LocalDateTime.of(2026, 10, 20, 14, 30),
            "Functional Test",
            TEST_EMAIL,
            "Example Legal Ltd",
            LocalDate.of(2027, 3, 27),
            CallVolume.LOW,
            List.of("Scheduling and Listing Court Schedule", "Refdata Court Hearing Courthouses"),
            "Hearing outcomes for listed cases, to populate a case tracker.",
            // The form stopped asking this, so a request made now carries no answer.
            null,
            OrganisationType.EXTERNAL,
            List.of(DataRecipient.OWN_TEAM, DataRecipient.SUPPLIER),
            "Our delivery partner runs the ingest.",
            DataCombined.YES,
            "Joined to our own case tracker to measure turnaround.",
            "AMP-FUNCTEST"
        );
        assertThatCode(() -> notifyService.send(template)).doesNotThrowAnyException();
    }

    @Test
    void notify_should_send_email_to_the_marketplace_team() {
        ProductionRequestMarketplaceEmail template = new ProductionRequestMarketplaceEmail(
            TEST_EMAIL,
            "Case Viewer",
            LocalDateTime.of(2026, 10, 20, 14, 30),
            "Functional Test",
            TEST_EMAIL,
            OrganisationType.EXTERNAL,
            "Example Legal Ltd",
            LocalDate.of(2027, 3, 27),
            CallVolume.LOW,
            List.of("Scheduling and Listing Court Schedule", "Refdata Court Hearing Courthouses"),
            "AMP-FUNCTEST"
        );
        assertThatCode(() -> notifyService.send(template)).doesNotThrowAnyException();
    }

    // One template picks its paragraph from the flags we send, so a flag Notify reads
    // differently from us renders the wrong email rather than failing.
    @ParameterizedTest
    @EnumSource(Decision.class)
    void notify_should_send_the_decision_email_for_every_outcome(final Decision decision) {
        assertThatCode(() -> notifyService.send(
            decisionEmail(decision, "Message from the functional test."))).doesNotThrowAnyException();
    }

    @Test
    void notify_should_send_a_decision_nobody_wrote_a_message_on() {
        assertThatCode(() -> notifyService.send(
            decisionEmail(Decision.APPROVED, null))).doesNotThrowAnyException();
    }

    private static ProductionRequestDecisionEmail decisionEmail(final Decision decision, final String message) {
        return new ProductionRequestDecisionEmail(
            TEST_EMAIL,
            "Case Viewer",
            "AMP-FUNCTEST",
            decision,
            message,
            "DataAccessPanel@justice.gov.uk",
            "https://amp-marketplace-web.sandbox.platform.hmcts.net"
        );
    }
}
