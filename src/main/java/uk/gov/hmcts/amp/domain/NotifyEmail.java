package uk.gov.hmcts.amp.domain;

import java.util.Locale;
import java.util.Map;

public interface NotifyEmail {

    String getTemplateId();

    // A metric tag, so never an address, reference or template id.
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
