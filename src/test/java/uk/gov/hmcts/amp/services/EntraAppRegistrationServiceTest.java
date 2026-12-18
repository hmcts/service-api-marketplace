package uk.gov.hmcts.amp.services;

import com.azure.core.credential.AccessToken;
import com.azure.core.credential.TokenCredential;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import uk.gov.hmcts.amp.config.EntraProperties;
import uk.gov.hmcts.amp.domain.ApiGrant;
import uk.gov.hmcts.amp.domain.AppRegistration;
import uk.gov.hmcts.amp.metrics.DependencyMetrics;

import java.time.OffsetDateTime;
import java.util.List;

import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The real Graph SDK against a mock Entra, so the calls it makes are visible. */
class EntraAppRegistrationServiceTest {

    private static final String OBJECT_ID = "11111111-1111-1111-1111-111111111111";
    private static final String CLIENT_ID = "22222222-2222-2222-2222-222222222222";
    private static final String KEY_ID = "33333333-3333-3333-3333-333333333333";
    private static final String OLD_KEY_ID = "77777777-7777-7777-7777-777777777777";
    private static final String API_SP_ID = "44444444-4444-4444-4444-444444444444";
    private static final String CONSUMER_SP_ID = "55555555-5555-5555-5555-555555555555";
    private static final String ROLE_ID = "66666666-6666-6666-6666-666666666666";
    private static final String API_CLIENT_ID = "99999999-9999-9999-9999-999999999999";
    private static final List<ApiGrant> SLC_GRANT = List.of(new ApiGrant("slc", API_CLIENT_ID, "app.read"));
    private static final String ASSIGNED_TO = "/servicePrincipals/" + API_SP_ID + "/appRoleAssignedTo";
    private static final int ATTEMPTS = 4;
    // Entra's answer while an add is settling; the SDK would retry a 503 itself.
    private static final String CONCURRENT_REQUESTS = """
        {"error":{"code":"Request_MultipleObjectsWithSameKeyValue",
         "message":"Error due to concurrent requests being made to the tenant."}}""";

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final DependencyMetrics metrics = new DependencyMetrics(registry);
    private WireMockServer mockEntra;
    private EntraAppRegistrationService service;

    @BeforeEach
    void startMockEntra() {
        mockEntra = new WireMockServer(wireMockConfig().dynamicPort());
        mockEntra.start();

        // A token the mock never checks, so the test needs no credential and reaches no network.
        TokenCredential noRealCredential = request ->
            Mono.just(new AccessToken("a-graph-token", OffsetDateTime.MAX));
        GraphServiceClient sdk = new GraphServiceClient(noRealCredential, "https://graph.microsoft.com/.default");
        sdk.getRequestAdapter().setBaseUrl(mockEntra.baseUrl());

        service = new EntraAppRegistrationService(sdk, properties("a-secret"), metrics);
    }

    @AfterEach
    void stopMockEntra() {
        mockEntra.stop();
    }

    @Test
    void registering_an_application_should_make_the_three_graph_calls_and_return_the_secret() {
        stubRegistrationCalls();

        AppRegistration registered = service.register("Team Alpha", List.of());

        assertThat(registered.objectId()).isEqualTo(OBJECT_ID);
        assertThat(registered.clientId()).isEqualTo(CLIENT_ID);
        assertThat(registered.clientSecret()).isEqualTo("the-secret-shown-once");
        assertThat(registered.keyId()).isEqualTo(KEY_ID);

        mockEntra.verify(postRequestedFor(urlPathEqualTo("/applications"))
            .withRequestBody(equalToJson("{\"displayName\":\"Team Alpha\"}", true, true)));
        // The service principal is created from the client id, not the object id.
        mockEntra.verify(postRequestedFor(urlPathEqualTo("/servicePrincipals"))
            .withRequestBody(equalToJson("{\"appId\":\"" + CLIENT_ID + "\"}", true, true)));
        // addPassword addresses the application by object id, which only the create response carries.
        mockEntra.verify(postRequestedFor(urlPathEqualTo("/applications/" + OBJECT_ID + "/addPassword")));
    }

    @Test
    void registering_with_roles_should_grant_them_in_the_same_call() {
        stubRegistrationCalls();
        stubServicePrincipalLookups();
        stubApiRoles();
        mockEntra.stubFor(post(urlPathEqualTo(ASSIGNED_TO)).willReturn(json("{\"id\":\"assignment-1\"}")));

        AppRegistration registered = service.register("Team Alpha", SLC_GRANT);

        assertThat(registered.roles()).containsExactly("slc");
        // Assigned on the API's principal, naming the consumer as principalId - not the other way round.
        mockEntra.verify(postRequestedFor(urlPathEqualTo(ASSIGNED_TO)).withRequestBody(equalToJson("""
            {"principalId":"%s","resourceId":"%s","appRoleId":"%s"}"""
            .formatted(CONSUMER_SP_ID, API_SP_ID, ROLE_ID), true, true)));
    }

    @Test
    void granting_a_role_should_assign_it_on_the_apis_service_principal() {
        stubServicePrincipalLookups();
        stubApiRoles();
        mockEntra.stubFor(post(urlPathEqualTo(ASSIGNED_TO)).willReturn(json("{\"id\":\"assignment-1\"}")));

        service.grantApiAccess(CLIENT_ID, API_CLIENT_ID, "app.read");

        // Assigned on the API's principal, naming the consumer as principalId - not the other way round.
        mockEntra.verify(postRequestedFor(urlPathEqualTo(ASSIGNED_TO)).withRequestBody(equalToJson("""
            {"principalId":"%s","resourceId":"%s","appRoleId":"%s"}"""
            .formatted(CONSUMER_SP_ID, API_SP_ID, ROLE_ID), true, true)));
        assertThat(calls("graph", "grant_role", "success")).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({
        "400, Permission being assigned already exists on the object.",
        "409, Permission being assigned already exists on the object.",
        "400, EntitlementGrant entry already exists.",
    })
    void granting_a_role_the_application_already_holds_should_count_as_granted(final int status,
                                                                               final String message) {
        stubServicePrincipalLookups();
        stubApiRoles();
        mockEntra.stubFor(post(urlPathEqualTo(ASSIGNED_TO)).willReturn(graphError(status, message)));
        // Reading it back can lag behind the grant, so it must not be needed.
        stubAssignments("{\"value\":[]}");

        service.grantApiAccess(CLIENT_ID, API_CLIENT_ID, "app.read");

        mockEntra.verify(1, postRequestedFor(urlPathEqualTo(ASSIGNED_TO)));
        mockEntra.verify(0, getRequestedFor(
            urlPathEqualTo("/servicePrincipals/" + CONSUMER_SP_ID + "/appRoleAssignments")));
        // Not a failure, so the dependency alert does not fire.
        assertThat(calls("graph", "grant_role", "success")).isEqualTo(1);
        assertThat(registry.find(DependencyMetrics.CALLS).tag("operation", "grant_role")
            .tag("outcome", "client_error").timer()).isNull();
    }

    @Test
    void grant_should_be_assigned_again_while_graph_does_not_know_the_new_service_principal_yet() {
        stubServicePrincipalLookups();
        stubApiRoles();
        mockEntra.stubFor(post(urlPathEqualTo(ASSIGNED_TO)).inScenario("replication")
            .whenScenarioStateIs(Scenario.STARTED).willSetStateTo("replicated")
            .willReturn(graphError(400, "Not a valid reference update.")));
        mockEntra.stubFor(post(urlPathEqualTo(ASSIGNED_TO)).inScenario("replication")
            .whenScenarioStateIs("replicated").willReturn(json("{\"id\":\"assignment-1\"}")));

        service.grantApiAccess(CLIENT_ID, API_CLIENT_ID, "app.read");

        // Each attempt sends the whole body: a Kiota model reused across attempts sends it only once.
        mockEntra.verify(2, postRequestedFor(urlPathEqualTo(ASSIGNED_TO)).withRequestBody(equalToJson("""
            {"principalId":"%s","resourceId":"%s","appRoleId":"%s"}"""
            .formatted(CONSUMER_SP_ID, API_SP_ID, ROLE_ID), true, true)));
        // One grant, timed once as a success: the alert only sees grants that really failed.
        assertThat(calls("graph", "grant_role", "success")).isEqualTo(1);
        assertThat(registry.find(DependencyMetrics.CALLS).tag("operation", "grant_role")
            .tag("outcome", "client_error").timer()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"400, Unable to read the company information from the directory.",
        "404, Resource does not exist or one of its queried reference-property objects are not present."})
    void grant_should_be_assigned_again_while_graph_is_still_replicating(final int status, final String message) {
        stubServicePrincipalLookups();
        stubApiRoles();
        mockEntra.stubFor(post(urlPathEqualTo(ASSIGNED_TO)).inScenario("replication")
            .whenScenarioStateIs(Scenario.STARTED).willSetStateTo("replicated")
            .willReturn(graphError(status, message)));
        mockEntra.stubFor(post(urlPathEqualTo(ASSIGNED_TO)).inScenario("replication")
            .whenScenarioStateIs("replicated").willReturn(json("{\"id\":\"assignment-1\"}")));

        service.grantApiAccess(CLIENT_ID, API_CLIENT_ID, "app.read");

        mockEntra.verify(2, postRequestedFor(urlPathEqualTo(ASSIGNED_TO)));
        assertThat(calls("graph", "grant_role", "success")).isEqualTo(1);
    }

    @Test
    void refused_grant_the_application_does_not_hold_should_still_fail() {
        stubServicePrincipalLookups();
        stubApiRoles();
        mockEntra.stubFor(post(urlPathEqualTo(ASSIGNED_TO)).willReturn(graphError(400,
            "Not a valid reference update.")));
        stubAssignments("{\"value\":[]}");

        assertThatThrownBy(() -> service.grantApiAccess(CLIENT_ID, API_CLIENT_ID, "app.read"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));

        // Still unknown after every attempt: the configured limit, then the refusal.
        mockEntra.verify(ATTEMPTS, postRequestedFor(urlPathEqualTo(ASSIGNED_TO)));
        assertThat(calls("graph", "grant_role", "client_error")).isEqualTo(1);
    }

    @Test
    void any_other_refusal_should_not_be_assigned_again() {
        stubServicePrincipalLookups();
        stubApiRoles();
        mockEntra.stubFor(post(urlPathEqualTo(ASSIGNED_TO)).willReturn(graphError(400,
            "Invalid value specified for property 'appRoleId'.")));
        stubAssignments("{\"value\":[]}");

        assertThatThrownBy(() -> service.grantApiAccess(CLIENT_ID, API_CLIENT_ID, "app.read"))
            .isInstanceOf(ResponseStatusException.class);

        mockEntra.verify(1, postRequestedFor(urlPathEqualTo(ASSIGNED_TO)));
    }

    @Test
    void revoking_a_role_should_delete_the_assignment_from_the_apis_service_principal() {
        stubServicePrincipalLookups();
        stubApiRoles();
        stubAssignments("""
            {"value":[{"id":"assign-1","appRoleId":"%s","resourceId":"%s"}]}"""
            .formatted(ROLE_ID, API_SP_ID));
        mockEntra.stubFor(delete(urlPathEqualTo(ASSIGNED_TO + "/assign-1"))
            .willReturn(aResponse().withStatus(204)));

        service.revokeApiAccess(CLIENT_ID, API_CLIENT_ID, "app.read");

        mockEntra.verify(deleteRequestedFor(urlPathEqualTo(ASSIGNED_TO + "/assign-1")));
    }

    @Test
    void revoking_a_role_the_application_does_not_hold_should_delete_nothing() {
        stubServicePrincipalLookups();
        stubApiRoles();
        stubAssignments("{\"value\":[]}");

        service.revokeApiAccess(CLIENT_ID, API_CLIENT_ID, "app.read");

        mockEntra.verify(0, deleteRequestedFor(urlPathMatching(ASSIGNED_TO + "/.*")));
    }

    @Test
    void revoking_a_role_held_on_another_api_should_leave_it_alone() {
        stubServicePrincipalLookups();
        stubApiRoles();
        // The same role value on a different resource: matching on the role id alone would take it.
        stubAssignments("""
            {"value":[{"id":"assign-1","appRoleId":"%s","resourceId":"%s"}]}"""
            .formatted(ROLE_ID, CONSUMER_SP_ID));

        service.revokeApiAccess(CLIENT_ID, API_CLIENT_ID, "app.read");

        mockEntra.verify(0, deleteRequestedFor(urlPathMatching(ASSIGNED_TO + "/.*")));
    }

    @Test
    void refused_removal_should_name_the_permission_that_is_missing() {
        stubServicePrincipalLookups();
        stubApiRoles();
        stubAssignments("""
            {"value":[{"id":"assign-1","appRoleId":"%s","resourceId":"%s"}]}"""
            .formatted(ROLE_ID, API_SP_ID));
        mockEntra.stubFor(delete(urlPathEqualTo(ASSIGNED_TO + "/assign-1"))
            .willReturn(aResponse().withStatus(403)));

        assertThatThrownBy(() -> service.revokeApiAccess(CLIENT_ID, API_CLIENT_ID, "app.read"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR))
            .hasMessageContaining("AppRoleAssignment.ReadWrite.All");
    }

    @Test
    void role_the_api_does_not_offer_should_say_what_it_does_offer() {
        stubServicePrincipalLookups();
        stubApiRoles();

        assertThatThrownBy(() -> service.grantApiAccess(CLIENT_ID, API_CLIENT_ID, "nonsense"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST))
            .hasMessageContaining("app.read");
    }

    @Test
    void refused_assignment_should_name_the_permission_that_is_missing() {
        stubServicePrincipalLookups();
        stubApiRoles();
        mockEntra.stubFor(post(urlPathEqualTo(ASSIGNED_TO)).willReturn(aResponse().withStatus(403)));

        assertThatThrownBy(() -> service.grantApiAccess(CLIENT_ID, API_CLIENT_ID, "app.read"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                // Not 503: a missing consent grant is not temporary, and 503 invites endless retrying.
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR))
            .hasMessageContaining("AppRoleAssignment.ReadWrite.All");

        // The caller decides whether to retry, so the service asks exactly once.
        mockEntra.verify(1, postRequestedFor(urlPathEqualTo(ASSIGNED_TO)));
    }

    @Test
    void reading_one_application_should_name_the_roles_it_holds() {
        stubApplicationList();
        stubServicePrincipalLookups();
        stubApiRoles();
        stubAssignments("""
            {"value":[{"id":"assign-1","appRoleId":"%s","resourceId":"%s"}]}"""
            .formatted(ROLE_ID, API_SP_ID));

        AppRegistration detail = service.get(CLIENT_ID);

        // Graph answers with the role's id, and names the resource it belongs to.
        assertThat(detail.roles()).containsExactly("app.read");
        assertThat(detail.clientId()).isEqualTo(CLIENT_ID);
        assertThat(detail.clientSecret()).isNull();
    }

    @Test
    void reading_an_application_that_is_not_there_should_be_not_found() {
        mockEntra.stubFor(get(urlPathEqualTo("/applications")).willReturn(json("{\"value\":[]}")));

        assertThatThrownBy(() -> service.get(CLIENT_ID))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void listing_applications_should_return_what_is_needed_to_recognise_and_remove_them() {
        mockEntra.stubFor(get(urlPathEqualTo("/applications")).willReturn(json("""
            {"value":[
              {"id":"obj-2","appId":"app-2","displayName":"newer","createdDateTime":"2026-06-07T08:09:10Z"},
              {"id":"obj-1","appId":"app-1","displayName":"older","createdDateTime":"2026-01-02T03:04:05Z"}
            ]}""")));

        List<AppRegistration> found = service.list();

        assertThat(found).extracting(AppRegistration::displayName).containsExactly("older", "newer");
        assertThat(found.getFirst().objectId()).isEqualTo("obj-1");
        assertThat(found.getFirst().created()).isNotNull();
        // $orderby on applications is refused by Graph unless the request opts into advanced queries.
        mockEntra.verify(getRequestedFor(urlPathEqualTo("/applications")).withoutQueryParam("$orderby"));
    }

    @Test
    void listing_applications_should_follow_graphs_paging_rather_than_stop_at_the_first_page() {
        mockEntra.stubFor(get(urlPathEqualTo("/applications")).willReturn(json("""
            {"value":[{"id":"obj-1","appId":"app-1","displayName":"page one"}],
             "@odata.nextLink":"%s/applications?$skiptoken=abc"}""".formatted(mockEntra.baseUrl()))));
        mockEntra.stubFor(get(urlPathEqualTo("/applications")).withQueryParam("$skiptoken", equalTo("abc"))
            .willReturn(json("{\"value\":[{\"id\":\"obj-2\",\"appId\":\"app-2\",\"displayName\":\"page two\"}]}")));

        List<AppRegistration> found = service.list();

        assertThat(found).extracting(AppRegistration::displayName).containsExactly("page one", "page two");
    }

    @Test
    void regenerating_a_secret_should_add_the_new_one_before_removing_the_old() {
        stubApplicationList();
        stubAddPassword();
        mockEntra.stubFor(post(urlPathEqualTo("/applications/" + OBJECT_ID + "/removePassword"))
            .willReturn(aResponse().withStatus(204)));

        AppRegistration regenerated = service.regenerateSecret(CLIENT_ID, OLD_KEY_ID);

        assertThat(regenerated.clientSecret()).isEqualTo("the-secret-shown-once");
        assertThat(regenerated.keyId()).isEqualTo(KEY_ID);
        mockEntra.verify(postRequestedFor(urlPathEqualTo("/applications/" + OBJECT_ID + "/addPassword")));
        mockEntra.verify(postRequestedFor(urlPathEqualTo("/applications/" + OBJECT_ID + "/removePassword"))
            .withRequestBody(equalToJson("{\"keyId\":\"" + OLD_KEY_ID + "\"}", true, true)));
    }

    @Test
    void retrying_a_removal_should_send_the_key_id_on_every_attempt() {
        stubApplicationList();
        stubAddPassword();
        String removePassword = "/applications/" + OBJECT_ID + "/removePassword";
        mockEntra.stubFor(post(urlPathEqualTo(removePassword)).inScenario("busy once")
            .whenScenarioStateIs(STARTED)
            .willReturn(json(CONCURRENT_REQUESTS).withStatus(400)).willSetStateTo("retrying"));
        mockEntra.stubFor(post(urlPathEqualTo(removePassword)).inScenario("busy once")
            .whenScenarioStateIs("retrying")
            .willReturn(aResponse().withStatus(204)));

        AppRegistration regenerated = service.regenerateSecret(CLIENT_ID, OLD_KEY_ID);

        assertThat(regenerated.keyId()).isEqualTo(KEY_ID);
        // Entra refuses the removal while the add settles, so the retry must carry the key id too.
        mockEntra.verify(2, postRequestedFor(urlPathEqualTo(removePassword))
            .withRequestBody(equalToJson("{\"keyId\":\"" + OLD_KEY_ID + "\"}", true, true)));
    }

    @Test
    void regenerating_should_add_the_secret_again_while_entra_is_busy_with_another_write() {
        stubApplicationList();
        String addPassword = "/applications/" + OBJECT_ID + "/addPassword";
        mockEntra.stubFor(post(urlPathEqualTo(addPassword)).inScenario("busy once")
            .whenScenarioStateIs(STARTED)
            .willReturn(json(CONCURRENT_REQUESTS).withStatus(409)).willSetStateTo("settled"));
        mockEntra.stubFor(post(urlPathEqualTo(addPassword)).inScenario("busy once")
            .whenScenarioStateIs("settled")
            .willReturn(json("{\"keyId\":\"" + KEY_ID + "\",\"secretText\":\"the-secret-shown-once\"}")));
        mockEntra.stubFor(post(urlPathEqualTo("/applications/" + OBJECT_ID + "/removePassword"))
            .willReturn(aResponse().withStatus(204)));

        AppRegistration regenerated = service.regenerateSecret(CLIENT_ID, OLD_KEY_ID);

        // Entra answers 409 for this one, not the 400 it gives for other writes that are settling.
        assertThat(regenerated.keyId()).isEqualTo(KEY_ID);
        mockEntra.verify(2, postRequestedFor(urlPathEqualTo(addPassword)));
    }

    @Test
    void regenerating_should_remove_the_old_secret_again_while_entra_does_not_know_it_yet() {
        stubApplicationList();
        stubAddPassword();
        String removePassword = "/applications/" + OBJECT_ID + "/removePassword";
        mockEntra.stubFor(post(urlPathEqualTo(removePassword)).inScenario("replicating")
            .whenScenarioStateIs(STARTED)
            .willReturn(graphError(400, "No password credential found with keyId as '" + OLD_KEY_ID + "'."))
            .willSetStateTo("replicated"));
        mockEntra.stubFor(post(urlPathEqualTo(removePassword)).inScenario("replicating")
            .whenScenarioStateIs("replicated")
            .willReturn(aResponse().withStatus(204)));

        AppRegistration regenerated = service.regenerateSecret(CLIENT_ID, OLD_KEY_ID);

        // A secret added seconds before can be unknown to the replica that serves the removal.
        // Taken as removed, the old secret would keep working.
        assertThat(regenerated.keyId()).isEqualTo(KEY_ID);
        mockEntra.verify(2, postRequestedFor(urlPathEqualTo(removePassword))
            .withRequestBody(equalToJson("{\"keyId\":\"" + OLD_KEY_ID + "\"}", true, true)));
    }

    @Test
    void an_old_secret_entra_never_finds_should_still_fail_the_regenerate() {
        stubApplicationList();
        stubAddPassword();
        String removePassword = "/applications/" + OBJECT_ID + "/removePassword";
        mockEntra.stubFor(post(urlPathEqualTo(removePassword)).withRequestBody(containing(OLD_KEY_ID))
            .willReturn(graphError(400, "No password credential found with keyId as '" + OLD_KEY_ID + "'.")));
        mockEntra.stubFor(post(urlPathEqualTo(removePassword)).withRequestBody(containing(KEY_ID))
            .willReturn(aResponse().withStatus(204)));

        assertThatThrownBy(() -> service.regenerateSecret(CLIENT_ID, OLD_KEY_ID))
            .isInstanceOf(ResponseStatusException.class);

        mockEntra.verify(ATTEMPTS, postRequestedFor(urlPathEqualTo(removePassword))
            .withRequestBody(containing(OLD_KEY_ID)));
        mockEntra.verify(postRequestedFor(urlPathEqualTo(removePassword)).withRequestBody(containing(KEY_ID)));
    }

    @Test
    void regenerating_a_secret_that_cannot_replace_the_old_one_should_take_the_new_one_away() {
        stubApplicationList();
        stubAddPassword();
        mockEntra.stubFor(post(urlPathEqualTo("/applications/" + OBJECT_ID + "/removePassword"))
            .withRequestBody(containing(OLD_KEY_ID)).willReturn(aResponse().withStatus(403)));
        mockEntra.stubFor(post(urlPathEqualTo("/applications/" + OBJECT_ID + "/removePassword"))
            .withRequestBody(containing(KEY_ID)).willReturn(aResponse().withStatus(204)));

        assertThatThrownBy(() -> service.regenerateSecret(CLIENT_ID, OLD_KEY_ID))
            .isInstanceOf(ResponseStatusException.class);

        // The old secret is the one the consumer still holds, so the unused replacement goes.
        mockEntra.verify(postRequestedFor(urlPathEqualTo("/applications/" + OBJECT_ID + "/removePassword"))
            .withRequestBody(containing(KEY_ID)));
    }

    @Test
    void regenerating_a_secret_for_an_unknown_client_id_should_not_add_one() {
        mockEntra.stubFor(get(urlPathEqualTo("/applications")).willReturn(json("{\"value\":[]}")));

        assertThatThrownBy(() -> service.regenerateSecret(CLIENT_ID, OLD_KEY_ID))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("No application with client id");

        mockEntra.verify(0, postRequestedFor(urlPathEqualTo("/applications/" + OBJECT_ID + "/addPassword")));
    }

    @Test
    void deleting_an_application_should_find_its_object_id_from_the_client_id() {
        stubApplicationList();
        mockEntra.stubFor(delete(urlPathMatching("/applications/.*")).willReturn(aResponse().withStatus(204)));

        service.delete(CLIENT_ID);

        // The caller names the client id; Graph needs the object id, which is looked up rather than asked for.
        mockEntra.verify(deleteRequestedFor(urlPathEqualTo("/applications/" + OBJECT_ID)));
    }

    @Test
    void finding_an_application_should_ask_graph_for_that_client_id_rather_than_list_them_all() {
        stubApplicationList();
        mockEntra.stubFor(delete(urlPathMatching("/applications/.*")).willReturn(aResponse().withStatus(204)));

        service.delete(CLIENT_ID);

        mockEntra.verify(1, getRequestedFor(urlPathEqualTo("/applications")));
        mockEntra.verify(getRequestedFor(urlPathEqualTo("/applications"))
            .withQueryParam("$filter", equalTo("appId eq '" + CLIENT_ID + "'")));
        assertThat(calls(DependencyMetrics.GRAPH, "find_application", "success")).isEqualTo(1);
    }

    @Test
    void removing_a_just_registered_application_should_go_straight_to_its_object_id() {
        mockEntra.stubFor(delete(urlPathEqualTo("/applications/" + OBJECT_ID)).willReturn(aResponse().withStatus(204)));

        service.deleteRegistered(AppRegistration.registered(OBJECT_ID, CLIENT_ID, "secret", "key", List.of(), null));

        mockEntra.verify(deleteRequestedFor(urlPathEqualTo("/applications/" + OBJECT_ID)));
        mockEntra.verify(0, getRequestedFor(urlPathEqualTo("/applications")));
    }

    @Test
    void service_principal_that_404s_on_a_stale_replica_should_be_retried_until_it_appears() {
        stubCreateApplication();
        stubAddPassword();
        // Graph's read replicas lag the write that created the application: the first attempt misses it.
        mockEntra.stubFor(post(urlPathEqualTo("/servicePrincipals")).inScenario("replication")
            .whenScenarioStateIs(STARTED)
            .willReturn(aResponse().withStatus(404))
            .willSetStateTo("replicated"));
        mockEntra.stubFor(post(urlPathEqualTo("/servicePrincipals")).inScenario("replication")
            .whenScenarioStateIs("replicated")
            .willReturn(json("{\"id\":\"sp-1\"}")));

        assertThat(service.register("Team Alpha", List.of()).clientId()).isEqualTo(CLIENT_ID);

        mockEntra.verify(2, postRequestedFor(urlPathEqualTo("/servicePrincipals")));
    }

    @Test
    void service_principal_not_yet_replicated_should_be_waited_for_rather_than_failing() {
        stubRegistrationCalls();
        stubApiRoles();
        mockEntra.stubFor(get(urlPathEqualTo("/servicePrincipals"))
            .withQueryParam("$filter", equalTo("appId eq '" + API_CLIENT_ID + "'"))
            .willReturn(json("{\"value\":[{\"id\":\"" + API_SP_ID + "\"}]}")));
        // The consumer's own principal was made seconds ago: the first read misses it.
        mockEntra.stubFor(get(urlPathEqualTo("/servicePrincipals"))
            .withQueryParam("$filter", equalTo("appId eq '" + CLIENT_ID + "'"))
            .inScenario("replication").whenScenarioStateIs(STARTED)
            .willReturn(json("{\"value\":[]}"))
            .willSetStateTo("replicated"));
        mockEntra.stubFor(get(urlPathEqualTo("/servicePrincipals"))
            .withQueryParam("$filter", equalTo("appId eq '" + CLIENT_ID + "'"))
            .inScenario("replication").whenScenarioStateIs("replicated")
            .willReturn(json("{\"value\":[{\"id\":\"" + CONSUMER_SP_ID + "\"}]}")));
        mockEntra.stubFor(post(urlPathEqualTo(ASSIGNED_TO)).willReturn(json("{\"id\":\"assignment-1\"}")));

        assertThat(service.register("Team Alpha", SLC_GRANT).roles()).containsExactly("slc");
    }

    @Test
    void service_principal_that_never_appears_should_give_up_rather_than_retry_forever() {
        stubCreateApplication();
        mockEntra.stubFor(post(urlPathEqualTo("/servicePrincipals")).willReturn(aResponse().withStatus(404)));

        assertThatThrownBy(() -> service.register("Team Alpha", List.of()))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("Could not register the application");

        mockEntra.verify(ATTEMPTS, postRequestedFor(urlPathEqualTo("/servicePrincipals")));
    }

    @Test
    void refusal_that_is_not_replication_lag_should_not_be_retried() {
        stubCreateApplication();
        mockEntra.stubFor(post(urlPathEqualTo("/servicePrincipals")).willReturn(json("{\"id\":\"sp-1\"}")));
        mockEntra.stubFor(post(urlPathEqualTo("/applications/" + OBJECT_ID + "/addPassword"))
            .willReturn(graphError(400, "Invalid value specified for property 'displayName'.")));
        mockEntra.stubFor(delete(urlPathMatching("/applications/.*")).willReturn(aResponse().withStatus(204)));

        assertThatThrownBy(() -> service.register("Team Alpha", List.of()))
            .isInstanceOf(ResponseStatusException.class);

        mockEntra.verify(1, postRequestedFor(urlPathEqualTo("/applications/" + OBJECT_ID + "/addPassword")));
    }

    @Test
    void new_applications_403_should_be_retried_as_its_ownership_replicates() {
        stubCreateApplication();
        mockEntra.stubFor(post(urlPathEqualTo("/servicePrincipals")).inScenario("ownership")
            .whenScenarioStateIs(STARTED).willSetStateTo("replicated")
            .willReturn(graphError(403, "When using this permission, the backing application of the service "
                + "principal being created must in the local tenant")));
        mockEntra.stubFor(post(urlPathEqualTo("/servicePrincipals")).inScenario("ownership")
            .whenScenarioStateIs("replicated").willReturn(json("{\"id\":\"sp-1\"}")));
        stubAddPassword();

        assertThat(service.register("Team Alpha", List.of()).clientId()).isEqualTo(CLIENT_ID);

        mockEntra.verify(2, postRequestedFor(urlPathEqualTo("/servicePrincipals")));
    }

    @Test
    void role_that_cannot_be_granted_should_take_the_new_application_away_again() {
        stubRegistrationCalls();
        stubServicePrincipalLookups();
        stubApiRoles();
        mockEntra.stubFor(post(urlPathEqualTo(ASSIGNED_TO)).willReturn(aResponse().withStatus(403)));
        mockEntra.stubFor(delete(urlPathMatching("/applications/.*")).willReturn(aResponse().withStatus(204)));

        assertThatThrownBy(() -> service.register("Team Alpha", SLC_GRANT))
            .isInstanceOf(ResponseStatusException.class);

        // A registration whose secret was shown but whose access failed is worse than none.
        mockEntra.verify(deleteRequestedFor(urlPathEqualTo("/applications/" + OBJECT_ID)));
        assertThat(calls("graph", "grant_role", "client_error")).isEqualTo(1);
        assertThat(calls("graph", "delete_application", "success")).isEqualTo(1);
    }

    @Test
    void registration_that_fails_after_the_application_exists_should_not_leave_it_behind() {
        stubCreateApplication();
        mockEntra.stubFor(post(urlPathEqualTo("/servicePrincipals")).willReturn(aResponse().withStatus(404)));
        mockEntra.stubFor(delete(urlPathMatching("/applications/.*")).willReturn(aResponse().withStatus(204)));

        assertThatThrownBy(() -> service.register("Team Alpha", List.of()))
            .isInstanceOf(ResponseStatusException.class);

        mockEntra.verify(deleteRequestedFor(urlPathEqualTo("/applications/" + OBJECT_ID)));
    }

    @Test
    void cleanup_that_also_fails_should_still_report_the_registration_failure() {
        stubCreateApplication();
        mockEntra.stubFor(post(urlPathEqualTo("/servicePrincipals")).willReturn(aResponse().withStatus(404)));
        mockEntra.stubFor(delete(urlPathMatching("/applications/.*")).willReturn(aResponse().withStatus(500)));

        assertThatThrownBy(() -> service.register("Team Alpha", List.of()))
            .isInstanceOf(ResponseStatusException.class)
            // Not "could not delete": the caller needs to know registration failed.
            .hasMessageContaining("Could not register the application")
            .satisfies(failure -> assertThat(failure.getSuppressed()).isNotEmpty());
    }

    @Test
    void an_unconfigured_credential_should_be_unavailable_rather_than_reaching_graph() {
        EntraAppRegistrationService unconfigured =
            new EntraAppRegistrationService(null, properties("NOT_SET"), metrics);

        assertThatThrownBy(unconfigured::list)
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    private EntraProperties properties(final String secret) {
        return new EntraProperties("a-tenant", "an-onboarding-app", secret,
            Map.of("slc", API_CLIENT_ID), ATTEMPTS, 1);
    }

    private void stubRegistrationCalls() {
        stubCreateApplication();
        mockEntra.stubFor(post(urlPathEqualTo("/servicePrincipals")).willReturn(json("{\"id\":\"sp-1\"}")));
        stubAddPassword();
    }

    private void stubCreateApplication() {
        mockEntra.stubFor(post(urlPathEqualTo("/applications"))
            .willReturn(json("{\"id\":\"" + OBJECT_ID + "\",\"appId\":\"" + CLIENT_ID + "\"}")));
    }

    private void stubAddPassword() {
        mockEntra.stubFor(post(urlPathEqualTo("/applications/" + OBJECT_ID + "/addPassword"))
            .willReturn(json("{\"keyId\":\"" + KEY_ID + "\",\"secretText\":\"the-secret-shown-once\"}")));
    }

    private void stubApplicationList() {
        mockEntra.stubFor(get(urlPathEqualTo("/applications"))
            .withQueryParam("$filter", equalTo("appId eq '" + CLIENT_ID + "'")).willReturn(json("""
            {"value":[{"id":"%s","appId":"%s","displayName":"Team Alpha"}]}"""
            .formatted(OBJECT_ID, CLIENT_ID))));
    }

    private void stubServicePrincipalLookups() {
        mockEntra.stubFor(get(urlPathEqualTo("/servicePrincipals"))
            .withQueryParam("$filter", equalTo("appId eq '" + CLIENT_ID + "'"))
            .willReturn(json("{\"value\":[{\"id\":\"" + CONSUMER_SP_ID + "\"}]}")));
        mockEntra.stubFor(get(urlPathEqualTo("/servicePrincipals"))
            .withQueryParam("$filter", equalTo("appId eq '" + API_CLIENT_ID + "'"))
            .willReturn(json("{\"value\":[{\"id\":\"" + API_SP_ID + "\"}]}")));
    }

    private void stubApiRoles() {
        mockEntra.stubFor(get(urlPathEqualTo("/servicePrincipals/" + API_SP_ID)).willReturn(json("""
            {"id":"%s","appRoles":[{"id":"%s","value":"app.read"}]}""".formatted(API_SP_ID, ROLE_ID))));
    }

    private void stubAssignments(final String body) {
        mockEntra.stubFor(get(urlPathEqualTo("/servicePrincipals/" + CONSUMER_SP_ID + "/appRoleAssignments"))
            .willReturn(json(body)));
    }

    private ResponseDefinitionBuilder graphError(final int status, final String message) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/json")
            .withBody("{\"error\":{\"code\":\"Request_BadRequest\",\"message\":\"" + message + "\"}}");
    }

    private ResponseDefinitionBuilder json(final String body) {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(body);
    }

    private double calls(final String system, final String operation, final String outcome) {
        return registry.get(DependencyMetrics.CALLS).tag("system", system).tag("operation", operation)
            .tag("outcome", outcome).timer().count();
    }
}
