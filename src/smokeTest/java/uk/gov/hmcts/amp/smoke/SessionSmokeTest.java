package uk.gov.hmcts.amp.smoke;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

class SessionSmokeTest {

    private final String testUrl = System.getenv().getOrDefault("TEST_URL", "http://localhost:8080");

    @Test
    void starting_a_session_without_a_token_should_be_refused() throws Exception {
        var request = HttpRequest.newBuilder()
            .uri(URI.create(testUrl + "/session"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(
                "{\"objectId\":\"00000000-0000-0000-0000-00000000510e\",\"email\":\"smoke-test@amp.example.com\"}"))
            .build();

        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(401);
    }
}
