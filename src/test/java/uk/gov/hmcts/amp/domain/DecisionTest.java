package uk.gov.hmcts.amp.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DecisionTest {

    @ParameterizedTest
    @EnumSource(Decision.class)
    void every_decision_should_carry_wording_a_requester_can_read(final Decision decision) {
        assertThat(decision.label()).isNotBlank().isNotEqualTo(decision.name());
    }

    @Test
    void the_validation_pattern_should_name_exactly_the_decisions_the_enum_holds() {
        assertThat(List.of(Pattern.compile("\\|").split(ProductionDecisionRequest.DECISIONS)))
            .containsExactlyInAnyOrderElementsOf(Arrays.stream(Decision.values()).map(Enum::name).toList());
    }

    @Test
    void status_the_enum_does_not_hold_should_say_so_rather_than_read_as_blank() {
        assertThatThrownBy(() -> Decision.fromStatus("SUBMITTED"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("SUBMITTED");
    }

    @Test
    void no_status_at_all_should_be_refused_rather_than_read_as_a_decision() {
        assertThatThrownBy(() -> Decision.fromStatus(null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void turning_somebody_down_or_asking_for_more_should_need_a_message() {
        assertThat(Decision.DECLINED.needsAMessage()).isTrue();
        assertThat(Decision.MORE_INFORMATION_NEEDED.needsAMessage()).isTrue();
        assertThat(Decision.APPROVED.needsAMessage()).isFalse();
        assertThat(Decision.IN_REVIEW.needsAMessage()).isFalse();
    }

    @Test
    void approving_without_a_message_should_be_allowed_where_declining_is_not() {
        assertThat(new ProductionDecisionRequest("APPROVED", null).isMessageGivenWhereItIsNeeded()).isTrue();
        assertThat(new ProductionDecisionRequest("DECLINED", null).isMessageGivenWhereItIsNeeded()).isFalse();
        assertThat(new ProductionDecisionRequest("DECLINED", "   ").isMessageGivenWhereItIsNeeded()).isFalse();
        assertThat(new ProductionDecisionRequest("DECLINED", "Too broad.").isMessageGivenWhereItIsNeeded()).isTrue();
    }

    @Test
    void decision_nobody_recognises_should_be_left_to_the_pattern_to_report() {
        assertThat(new ProductionDecisionRequest("MAYBE", null).isMessageGivenWhereItIsNeeded()).isTrue();
    }
}
