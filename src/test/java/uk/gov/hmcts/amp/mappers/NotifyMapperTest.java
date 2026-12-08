package uk.gov.hmcts.amp.mappers;

import org.junit.jupiter.api.Test;
import uk.gov.hmcts.amp.domain.Decision;
import uk.gov.hmcts.amp.entity.ProductionRequestEntity;
import uk.gov.hmcts.amp.entity.UserEntity;
import uk.gov.hmcts.amp.notify.templates.ProductionRequestConsumerEmail;
import uk.gov.hmcts.amp.notify.templates.ProductionRequestDecisionEmail;
import uk.gov.hmcts.amp.notify.templates.ProductionRequestPanelEmail;
import uk.gov.hmcts.amp.notify.templates.ProductionRequestMarketplaceEmail;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.list;

/**
 * The service tests mock this away, so every field a template carries is pinned here, by the
 * personalisation key Notify looks for rather than by our own field name.
 */
class NotifyMapperTest {

    private static final List<String> APIS =
        List.of("Scheduling and Listing Court Schedule", "Refdata Court Hearing Courthouses");
    private static final String INBOX = "api-marketplace-panel@hmcts.net";
    private static final String DATA_ACCESS_TEAM = "DataAccessPanel@justice.gov.uk";
    private static final String MARKETPLACE = "https://marketplace.example";

    private final NotifyMapper notifyMapper = new NotifyMapperImpl();

    @Test
    void the_requester_email_should_go_to_the_requester_with_their_own_details() {
        ProductionRequestConsumerEmail email =
            notifyMapper.toConsumerEmail(request(), user(), APIS);

        assertThat(email.getEmailAddress()).isEqualTo("ada.lovelace@hmcts.net");
        assertThat(email.getReference()).isEqualTo("AMP-ABCD2345");
        assertThat(email.getTemplateId()).isEqualTo(ProductionRequestConsumerEmail.TEMPLATE_ID);
        assertThat(email.getPersonalisation()).containsOnly(
            Map.entry("consumer_name", "Ada Lovelace"),
            Map.entry("application_name", "Case Viewer"),
            Map.entry("api_list", APIS));
    }

    @Test
    void the_review_email_should_go_to_the_inbox_and_carry_every_answer() {
        ProductionRequestPanelEmail email =
            notifyMapper.toPanelEmail(request(), user(), APIS, INBOX);

        assertThat(email.getEmailAddress()).isEqualTo(INBOX);
        assertThat(email.getReference()).isEqualTo("AMP-ABCD2345");
        assertThat(email.getTemplateId()).isEqualTo(ProductionRequestPanelEmail.TEMPLATE_ID);
        assertThat(email.getPersonalisation()).containsOnly(
            Map.entry("application_name", "Case Viewer"),
            Map.entry("submitted_date", "19 October 2026"),
            Map.entry("submitted_time", "2:30pm"),
            Map.entry("consumer_name", "Ada Lovelace"),
            Map.entry("consumer_email_address", "ada.lovelace@hmcts.net"),
            Map.entry("organisation_type", "Other external organisation"),
            Map.entry("consumer_team", "Example Legal Ltd"),
            Map.entry("go_live_date", "27 March 2027"),
            Map.entry("expected_call_volumes", "Low (under 1,000 calls per day)"),
            Map.entry("api_list", APIS),
            Map.entry("data_request_description", "Hearing outcomes for listed cases."),
            Map.entry("proposed_outputs", "A weekly outcomes report."),
            Map.entry("data_recipient_list",
                List.of("Me/my immediate team only", "Supplier/contract/delivery partner")),
            Map.entry("data_recipients_explanation", "Our delivery partner runs the ingest."),
            Map.entry("data_combined", "Yes"),
            Map.entry("data_combined_description", "Joined to our case tracker."));
    }

    @Test
    void the_review_email_should_fill_every_placeholder_the_notify_template_prints() {
        // These names belong to the Notify template, not to us. Notify fails the whole send
        // with a 400 when a template prints a placeholder the sender left out, so a rename
        // in the template is a breaking change until this list follows it.
        assertThat(notifyMapper.toPanelEmail(request(), user(), APIS, INBOX).getPersonalisation())
            .containsKeys("application_name", "submitted_date", "submitted_time", "consumer_name",
                "consumer_email_address", "organisation_type", "consumer_team", "go_live_date",
                "expected_call_volumes", "api_list", "data_request_description", "data_recipient_list",
                "data_recipients_explanation", "data_combined", "data_combined_description");
    }

    @Test
    void the_triage_answers_should_reach_the_reviewer_as_wording_and_not_as_slugs() {
        // The reviewer reads this email. own-team tells them nothing the form's own words do not.
        Map<String, Object> personalisation =
            notifyMapper.toPanelEmail(request(), user(), APIS, INBOX).getPersonalisation();

        assertThat(personalisation).containsEntry("organisation_type", "Other external organisation");
        assertThat(personalisation).containsEntry("data_combined", "Yes");
        assertThat(personalisation.get("data_recipient_list"))
            .asInstanceOf(list(String.class))
            .containsExactly("Me/my immediate team only", "Supplier/contract/delivery partner");
    }

    @Test
    void the_recipient_list_should_stay_a_list_so_notify_renders_it_as_bullets() {
        assertThat(notifyMapper.toPanelEmail(request(), user(), APIS, INBOX)
            .getPersonalisation().get("data_recipient_list")).isInstanceOf(List.class);
    }

    @Test
    void requests_made_before_the_triage_questions_should_send_empty_answers_not_fail() {
        // Map.ofEntries rejects a null outright, so an unanswered question would lose the
        // reviewer their whole email rather than one line of it.
        ProductionRequestEntity older = request();
        older.setOrganisationType(null);
        older.setDataRecipients(null);
        older.setDataRecipientsExplanation(null);
        older.setDataCombined(null);
        older.setDataCombinedDescription(null);

        Map<String, Object> personalisation =
            notifyMapper.toPanelEmail(older, user(), APIS, INBOX).getPersonalisation();

        assertThat(personalisation).containsEntry("organisation_type", "");
        assertThat(personalisation).containsEntry("data_recipient_list", List.of());
        assertThat(personalisation).containsEntry("data_recipients_explanation", "");
        assertThat(personalisation).containsEntry("data_combined", "");
        assertThat(personalisation).containsEntry("data_combined_description", "");
    }

    @Test
    void the_team_email_should_fill_every_placeholder_its_notify_template_prints() {
        // These names belong to the Notify template, not to us. A placeholder the sender leaves
        // out fails the whole send with a 400.
        ProductionRequestMarketplaceEmail email = notifyMapper.toMarketplaceEmail(request(), user(), APIS, INBOX);

        assertThat(email.getEmailAddress()).isEqualTo(INBOX);
        assertThat(email.getTemplateId()).isEqualTo(ProductionRequestMarketplaceEmail.TEMPLATE_ID);
        assertThat(email.getPersonalisation()).containsOnly(
            Map.entry("application_name", "Case Viewer"),
            Map.entry("submitted_date", "19 October 2026"),
            Map.entry("submitted_time", "2:30pm"),
            Map.entry("consumer_name", "Ada Lovelace"),
            Map.entry("consumer_email_address", "ada.lovelace@hmcts.net"),
            Map.entry("organisation_type", "Other external organisation"),
            Map.entry("consumer_team", "Example Legal Ltd"),
            Map.entry("go_live_date", "27 March 2027"),
            Map.entry("expected_call_volumes", "Low (under 1,000 calls per day)"),
            Map.entry("api_list", APIS));
    }

    @Test
    void the_team_email_should_carry_no_triage_answers_because_it_does_not_print_them() {
        // The Data Access Team decide the outcome. This one is a prompt to expect one.
        assertThat(notifyMapper.toMarketplaceEmail(request(), user(), APIS, INBOX).getPersonalisation())
            .doesNotContainKeys("data_recipient_list", "data_recipients_explanation",
                "data_combined", "data_combined_description", "data_request_description");
    }

    @Test
    void the_requester_should_never_be_copied_on_the_review_email() {
        ProductionRequestPanelEmail email =
            notifyMapper.toPanelEmail(request(), user(), APIS, INBOX);

        assertThat(email.getEmailAddress()).isNotEqualTo(user().getEmail());
    }

    @Test
    void the_api_list_should_stay_a_list_so_notify_renders_it_as_bullets() {
        // A joined String reaches Notify as one line of prose instead of bullet points.
        assertThat(notifyMapper.toConsumerEmail(request(), user(), APIS)
            .getPersonalisation().get("api_list")).isInstanceOf(List.class);
        assertThat(notifyMapper.toPanelEmail(request(), user(), APIS, INBOX)
            .getPersonalisation().get("api_list")).isInstanceOf(List.class);
    }

    @Test
    void user_with_no_surname_recorded_should_not_be_greeted_with_a_trailing_space() {
        UserEntity partial = user();
        partial.setLastName(null);

        assertThat(notifyMapper.toConsumerEmail(request(), partial, APIS)
            .getPersonalisation()).containsEntry("consumer_name", "Ada");
    }

    @Test
    void an_application_with_no_subscriptions_should_map_to_an_empty_list_not_a_missing_key() {
        assertThat(notifyMapper.toConsumerEmail(request(), user(), List.of())
            .getPersonalisation()).containsEntry("api_list", List.of());
        assertThat(notifyMapper.toPanelEmail(request(), user(), List.of(), INBOX)
            .getPersonalisation()).containsEntry("api_list", List.of());
    }

    @Test
    void the_decision_email_should_go_to_the_requester_with_what_they_were_told() {
        ProductionRequestEntity decided = request();
        decided.setDecisionMessage("Approved for the two APIs listed.");

        ProductionRequestDecisionEmail email = decisionEmail(decided, Decision.APPROVED);

        assertThat(email.getEmailAddress()).isEqualTo("ada.lovelace@hmcts.net");
        assertThat(email.getTemplateId()).isEqualTo(ProductionRequestDecisionEmail.TEMPLATE_ID);
        assertThat(email.getPersonalisation()).containsOnly(
            Map.entry("application_name", "Case Viewer"),
            Map.entry("reference", "AMP-ABCD2345"),
            Map.entry("decision", "Approved"),
            Map.entry("approved", "yes"),
            Map.entry("more_information_needed", "no"),
            Map.entry("has_message", "yes"),
            Map.entry("message", "Approved for the two APIs listed."),
            Map.entry("data_access_team_email", DATA_ACCESS_TEAM),
            Map.entry("request_link", MARKETPLACE + "/account/production-credentials/AMP-ABCD2345"),
            Map.entry("help_link", MARKETPLACE + "/help"));
    }

    @Test
    void asking_for_more_should_set_only_its_own_paragraph_and_leave_approval_off() {
        ProductionRequestEntity decided = request();
        decided.setDecisionMessage("Tell us which courts you serve.");

        assertThat(decisionEmail(decided, Decision.MORE_INFORMATION_NEEDED).getPersonalisation())
            .containsEntry("decision", "More information needed")
            .containsEntry("more_information_needed", "yes")
            .containsEntry("approved", "no")
            .containsEntry("has_message", "yes");
    }

    @Test
    void decision_recorded_without_a_message_should_reach_notify_as_an_empty_placeholder() {
        assertThat(decisionEmail(request(), Decision.IN_REVIEW).getPersonalisation())
            .containsEntry("message", "")
            .containsEntry("has_message", "no")
            .containsEntry("decision", "In review");
    }

    private ProductionRequestDecisionEmail decisionEmail(final ProductionRequestEntity request,
                                                         final Decision decision) {
        return notifyMapper.toDecisionEmail(request, user(), decision, DATA_ACCESS_TEAM, MARKETPLACE);
    }

    @Test
    void every_personalisation_key_should_be_snake_case_as_the_templates_spell_them() {
        // Notify matches a placeholder literally, so ((application name)) and ((application_name))
        // are two fields and the one nobody fills fails the whole send with a 400.
        Stream.of(notifyMapper.toConsumerEmail(request(), user(), APIS),
                notifyMapper.toPanelEmail(request(), user(), APIS, INBOX),
                notifyMapper.toMarketplaceEmail(request(), user(), APIS, INBOX),
                decisionEmail(request(), Decision.APPROVED))
            .flatMap(email -> email.getPersonalisation().keySet().stream())
            .forEach(key -> assertThat(key).matches("[a-z][a-z0-9_]*"));
    }

    private UserEntity user() {
        UserEntity user = new UserEntity();
        user.setEmail("ada.lovelace@hmcts.net");
        user.setFirstName("Ada");
        user.setLastName("Lovelace");
        return user;
    }

    private ProductionRequestEntity request() {
        ProductionRequestEntity request = new ProductionRequestEntity();
        request.setReference("AMP-ABCD2345");
        request.setApplicationName("Case Viewer");
        request.setSubmittedAt(LocalDateTime.of(2026, 10, 19, 14, 30));
        request.setOrganisation("Example Legal Ltd");
        request.setGoLiveDate(LocalDate.of(2027, 3, 27));
        request.setCallVolume("low");
        request.setDataRequest("Hearing outcomes for listed cases.");
        request.setProposedOutputs("A weekly outcomes report.");
        request.setOrganisationType("external");
        request.setDataRecipients(List.of("own-team", "supplier"));
        request.setDataRecipientsExplanation("Our delivery partner runs the ingest.");
        request.setDataCombined("yes");
        request.setDataCombinedDescription("Joined to our case tracker.");
        return request;
    }
}
