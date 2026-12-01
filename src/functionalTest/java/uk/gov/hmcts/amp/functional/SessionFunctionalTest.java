package uk.gov.hmcts.amp.functional;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("AMP-1514")
class SessionFunctionalTest {

    private static final String CLAIMS = "{\"objectId\":\"00000000-0000-0000-0000-0000000f0001\","
        + "\"email\":\"functional-test@amp.example.com\"}";
    // Shaped like a JWT, but signed by nobody.
    private static final String FORGED_TOKEN = "Bearer eyJhbGciOiJub25lIn0."
        + "eyJvaWQiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwZjAwMDEifQ.";

    private final FunctionalClient http = new FunctionalClient();

    @Test
    void session_should_be_refused_without_a_token_whatever_the_body_says() throws Exception {
        assertThat(http.post("/session", CLAIMS).statusCode()).isEqualTo(401);
    }

    @Test
    void session_should_be_refused_for_a_token_nobody_signed() throws Exception {
        assertThat(http.post("/session", CLAIMS, "Authorization", FORGED_TOKEN).statusCode()).isEqualTo(401);
    }
}
