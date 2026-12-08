package uk.gov.hmcts.amp.domain;

import java.util.Locale;
import java.util.Map;

/** An email Notify can send: which template, to whom, and what to fill it with. */
public interface NotifyEmail {

    String getTemplateId();

    /**
     * A fixed name for this kind of email, used as a metric tag: never an address, reference or template ID.
     * Taken from the class name, so ProductionRequestPanelEmail is production_request_panel.
     */
    default String getMetricName() {
        return getClass().getSimpleName()
            .replaceFirst("Email$", "")
            .replaceAll("([a-z0-9])([A-Z])", "$1_$2")
            .toLowerCase(Locale.ROOT);
    }

    String getEmailAddress();

    String getReference();

    Map<String, Object> getPersonalisation();
}
