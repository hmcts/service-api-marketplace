package uk.gov.hmcts.amp.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "notify")
public record NotifyProperties(String apiKey, String baseUrl, List<String> reviewInboxes,
                               List<String> ampTeamInboxes, String environmentName) {

    private static final String PRODUCTION = "PROD";

    // Anything not named production redirects, so an unnamed environment can't reach real inboxes.
    public boolean redirectingToRequester() {
        return !PRODUCTION.equalsIgnoreCase(environmentName);
    }

    public boolean configured() {
        return apiKey != null && !apiKey.isBlank();
    }

    public List<String> reviewers() {
        return inboxes(reviewInboxes);
    }

    public List<String> ampTeam() {
        return inboxes(ampTeamInboxes);
    }

    private static List<String> inboxes(final List<String> configured) {
        return configured == null ? List.of()
            : configured.stream().map(String::trim).filter(inbox -> !inbox.isEmpty()).toList();
    }
}
