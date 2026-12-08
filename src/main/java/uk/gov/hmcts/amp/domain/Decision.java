package uk.gov.hmcts.amp.domain;

import java.util.Arrays;

/** The constant is the status stored on the request, so a stored status names one of these. */
public enum Decision {

    IN_REVIEW("In review", false),
    MORE_INFORMATION_NEEDED("More information needed", true),
    APPROVED("Approved", false),
    DECLINED("Declined", true);

    private final String label;
    private final boolean needsAMessage;

    Decision(final String label, final boolean needsAMessage) {
        this.label = label;
        this.needsAMessage = needsAMessage;
    }

    public static Decision fromStatus(final String status) {
        if (status == null) {
            return null;
        }
        return Arrays.stream(values())
            .filter(decision -> decision.name().equals(status))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Decision has no value for '%s'.".formatted(status)));
    }

    public String label() {
        return label;
    }

    public boolean needsAMessage() {
        return needsAMessage;
    }
}
