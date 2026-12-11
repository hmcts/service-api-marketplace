package uk.gov.hmcts.amp.domain;

import java.util.List;

/** Temporary. */
public record NotifyTestRequest(String consumerName, String applicationName, List<String> apis,
                                String reference) {
}
