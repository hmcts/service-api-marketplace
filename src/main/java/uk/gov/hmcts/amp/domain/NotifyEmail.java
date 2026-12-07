package uk.gov.hmcts.amp.domain;

import java.util.Map;

/** An email Notify can send: which template, to whom, and what to fill it with. */
public interface NotifyEmail {

    String getTemplateId();

    /** A fixed name for this kind of email, used as a metric tag: never an address, reference or template ID. */
    String getMetricName();

    String getEmailAddress();

    String getReference();

    Map<String, Object> getPersonalisation();
}
