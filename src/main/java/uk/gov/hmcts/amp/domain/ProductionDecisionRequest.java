package uk.gov.hmcts.amp.domain;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Arrays;

public record ProductionDecisionRequest(

    @NotBlank(message = "Choose a decision.")
    @Pattern(regexp = DECISIONS,
        message = "Decision must be IN_REVIEW, MORE_INFORMATION_NEEDED, APPROVED or DECLINED.")
    String decision,

    @Size(max = 2000, message = "Message must be 2000 characters or fewer.")
    String message) {

    // The enum's own constants.
    public static final String DECISIONS = "IN_REVIEW|MORE_INFORMATION_NEEDED|APPROVED|DECLINED";

    // Unrecognised values pass here so the pattern reports them.
    @AssertTrue(message = "Tell the requester what you need or why you turned them down.")
    public boolean isMessageGivenWhereItIsNeeded() {
        return Arrays.stream(Decision.values())
            .filter(value -> value.name().equals(decision))
            .findFirst()
            .map(chosen -> !chosen.needsAMessage() || (message != null && !message.isBlank()))
            .orElse(true);
    }
}
