package uk.gov.hmcts.amp.notify.templates;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import uk.gov.hmcts.amp.domain.Decision;
import uk.gov.hmcts.amp.domain.NotifyEmail;

import java.util.Map;

@Getter
@RequiredArgsConstructor
public class ProductionRequestDecisionEmail implements NotifyEmail {

    public static final String TEMPLATE_ID = "ffc2360c-7ee0-47bd-980f-2f9be514cb75";

    private static final String REQUEST_PATH = "/account/production-credentials/";
    private static final String HELP_PATH = "/help";
    private static final String YES = "yes";
    private static final String NO = "no";

    private final String emailAddress;
    private final String applicationName;
    private final String reference;
    private final Decision decision;
    private final String decisionMessage;
    private final String dataAccessTeamEmail;
    private final String marketplaceUrl;

    @Override
    public String getTemplateId() {
        return TEMPLATE_ID;
    }

    @Override
    public Map<String, Object> getPersonalisation() {
        // A placeholder the template asks for and we stop sending fails the whole send with a 400.
        return Map.of("application_name", applicationName,
            "reference", reference,
            "decision", decision.label(),
            "approved", flag(decision == Decision.APPROVED),
            "more_information_needed", flag(decision == Decision.MORE_INFORMATION_NEEDED),
            "has_message", flag(decisionMessage != null && !decisionMessage.isBlank()),
            "message", decisionMessage == null ? "" : decisionMessage,
            "data_access_team_email", dataAccessTeamEmail == null ? "" : dataAccessTeamEmail,
            "request_link", marketplaceUrl + REQUEST_PATH + reference,
            "help_link", marketplaceUrl + HELP_PATH);
    }

    private static String flag(final boolean shown) {
        return shown ? YES : NO;
    }
}
