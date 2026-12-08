package uk.gov.hmcts.amp.config;

import org.junit.jupiter.api.Test;
import uk.gov.service.notify.NotificationClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class NotifyConfigTest {

    // Notify parses the service id and secret out of the key by position, so a stand-in still
    // has to be shaped like a real one.
    private static final String KEY = "amptest-00000000-0000-0000-0000-000000000000"
        + "-11111111-1111-1111-1111-111111111111";

    @Test
    void an_api_key_should_give_a_client_pointed_at_the_configured_notify() {
        assertThat(notifyConfig(KEY).notificationClient()).isInstanceOf(NotificationClient.class);
    }

    @Test
    void no_key_should_give_no_client_rather_than_stopping_the_application() {
        assertThat(notifyConfig("").notificationClient()).isNull();
    }

    @Test
    void null_key_should_be_treated_the_same_as_a_blank_one() {
        assertThat(new NotifyProperties(null, "https://notify.example", null, null, "PROD", null).configured()).isFalse();
    }

    @Test
    void marketplace_url_with_a_trailing_slash_should_not_double_it_in_a_link() {
        assertThat(url("https://marketplace.example/")).isEqualTo("https://marketplace.example");
        assertThat(url("  https://marketplace.example  ")).isEqualTo("https://marketplace.example");
    }

    @Test
    void an_environment_that_names_no_marketplace_or_reviewers_should_give_empty_rather_than_null() {
        final NotifyProperties notify = new NotifyProperties(KEY, "https://notify.example", null, null, "PROD", null);

        assertThat(notify.marketplace()).isEmpty();
        assertThat(notify.dataAccessTeam()).isEmpty();
    }

    @Test
    void the_data_access_team_should_be_the_first_review_inbox_whatever_the_environment() {
        assertThat(new NotifyProperties(KEY, "https://notify.example",
            List.of("DataAccessPanel@justice.gov.uk", "owner@justice.gov.uk"), null, "AAT", null)
            .dataAccessTeam()).isEqualTo("DataAccessPanel@justice.gov.uk");
    }

    private static String url(final String marketplaceUrl) {
        return new NotifyProperties(KEY, "https://notify.example", null, null, "PROD", marketplaceUrl)
            .marketplace();
    }

    private NotifyConfig notifyConfig(final String apiKey) {
        return new NotifyConfig(new NotifyProperties(apiKey, "https://notify.example", null, null, "PROD", null));
    }

}
