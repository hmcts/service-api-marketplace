package uk.gov.hmcts.amp.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import uk.gov.hmcts.amp.entity.UserEntity;
import uk.gov.hmcts.amp.repository.ApplicationApiRepository;
import uk.gov.hmcts.amp.repository.ApplicationRepository;
import uk.gov.hmcts.amp.repository.UserRepository;
import uk.gov.hmcts.amp.entity.AuditEventEntity;
import uk.gov.hmcts.amp.repository.AuditEventRepository;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static uk.gov.hmcts.amp.integration.SignedIn.signedInAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "admin.auth.tenant-id=99999999-8888-7777-6666-555555555555",
    "admin.auth.audience=the-web-app"})
@AutoConfigureMockMvc
@ContextConfiguration(initializers = TestContainersInitialise.class)
class AuditIntegrationTest {

    private static final String OID = "aaaaaaaa-1111-2222-3333-444444444444";
    private static final String CORRELATION_ID = "c0ffee12-0000-0000-0000-000000000001";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationApiRepository applicationApis;

    @Autowired
    private ApplicationRepository applications;

    @Autowired
    private UserRepository users;

    @Autowired
    private AuditEventRepository auditEvents;

    @Autowired
    private JdbcTemplate jdbc;

    private long lastSeenId;

    @BeforeEach
    void startWithNoUsers() {
        applicationApis.deleteAll();
        applications.deleteAll();
        users.deleteAll();
        markRows();
    }

    @Test
    void sign_in_should_save_a_success_row_with_the_correlation_id() throws Exception {
        signIn().andExpect(status().isOk());

        assertThat(newRows()).singleElement().satisfies(row -> assertThat(fields(row))
            .containsEntry("action", "USER_SIGNED_IN")
            .containsEntry("actor_oid", OID)
            .containsEntry("target", OID)
            .containsEntry("outcome", "SUCCESS")
            .containsEntry("status", "200")
            .containsEntry("endpoint", "POST /session")
            .containsEntry("correlation_id", CORRELATION_ID));
    }

    @Test
    void deleting_an_unknown_application_should_save_a_failure_row() throws Exception {
        signIn();
        markRows();

        mockMvc.perform(delete("/applications/no-such-client").with(signedInAs(OID)))
            .andExpect(status().isNotFound());

        assertThat(newRows()).singleElement().satisfies(row -> assertThat(fields(row))
            .containsEntry("action", "CONSUMER_APPLICATION_DELETED")
            .containsEntry("actor_oid", OID)
            .containsEntry("target", "no-such-client")
            .containsEntry("outcome", "FAILURE")
            .containsEntry("status", "404")
            .containsEntry("endpoint", "DELETE /applications/{clientId}"));
    }

    @Test
    void regenerating_a_secret_should_record_who_did_it_and_which_application() throws Exception {
        signIn();
        markRows();

        mockMvc.perform(post("/applications/no-such-client/secret").with(signedInAs(OID)))
            .andExpect(status().isNotFound());

        assertThat(newRows()).singleElement().satisfies(row -> assertThat(fields(row))
            .containsEntry("action", "CONSUMER_APPLICATION_SECRET_REGENERATED")
            .containsEntry("actor_oid", OID)
            .containsEntry("target", "no-such-client")
            .containsEntry("outcome", "FAILURE")
            .containsEntry("status", "404")
            .containsEntry("endpoint", "POST /applications/{clientId}/secret"));
    }

    @Test
    void an_admin_viewing_users_should_save_a_row_for_the_list_and_for_the_user() throws Exception {
        signIn();
        final UserEntity admin = users.findByEntraObjectId(OID).orElseThrow();
        users.save(admin);
        markRows();

        mockMvc.perform(adminGet("/admin/users")).andExpect(status().isOk());
        mockMvc.perform(adminGet("/admin/users/" + admin.getId())).andExpect(status().isOk());

        assertThat(newRows()).hasSize(2);
        assertThat(fields(newRows().get(0)))
            .containsEntry("action", "ADMIN_USERS_LISTED")
            .containsEntry("actor_oid", OID)
            .containsEntry("outcome", "SUCCESS")
            .containsEntry("endpoint", "GET /admin/users");
        assertThat(fields(newRows().get(1)))
            .containsEntry("action", "ADMIN_USER_VIEWED")
            .containsEntry("target", String.valueOf(admin.getId()))
            .containsEntry("outcome", "SUCCESS")
            .containsEntry("endpoint", "GET /admin/users/{userId}");
    }

    @Test
    void an_admin_using_the_support_lookup_should_save_a_row_for_the_list_and_for_the_user()
        throws Exception {
        signIn();
        final UserEntity admin = users.findByEntraObjectId(OID).orElseThrow();
        users.save(admin);
        markRows();

        mockMvc.perform(adminGet("/admin/users/lookup")).andExpect(status().isOk());
        mockMvc.perform(adminGet("/admin/users/lookup/" + OID)).andExpect(status().isOk());

        assertThat(newRows()).hasSize(2);
        assertThat(fields(newRows().get(0)))
            .containsEntry("action", "ADMIN_USERS_LISTED")
            .containsEntry("endpoint", "GET /admin/users/lookup");
        assertThat(fields(newRows().get(1)))
            .containsEntry("action", "ADMIN_USER_VIEWED")
            .containsEntry("target", OID)
            .containsEntry("endpoint", "GET /admin/users/lookup/{userId}");
    }

    @Test
    void an_admin_deciding_a_production_request_should_save_a_row_for_the_request() throws Exception {
        signIn();
        markRows();

        mockMvc.perform(post("/admin/production-requests/AMP-NOTHERE1/decision")
                .with(jwt().jwt(token -> token.claim("oid", OID))
                    .authorities(new SimpleGrantedAuthority("ROLE_amp_admin")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"decision\": \"APPROVED\"}"))
            .andExpect(status().isNotFound());

        assertThat(newRows()).singleElement().satisfies(row -> assertThat(fields(row))
            .containsEntry("action", "ADMIN_PRODUCTION_REQUEST_DECIDED")
            .containsEntry("actor_oid", OID)
            .containsEntry("target", "AMP-NOTHERE1")
            .containsEntry("outcome", "FAILURE")
            .containsEntry("status", "404")
            .containsEntry("endpoint", "POST /admin/production-requests/{reference}/decision"));
    }

    @Test
    void non_admin_trying_to_list_users_should_save_a_failure_row() throws Exception {
        signIn();
        markRows();

        mockMvc.perform(nonAdminGet("/admin/users").with(jwt().jwt(token -> token.claim("oid", OID))))
            .andExpect(status().isForbidden());

        assertThat(newRows()).singleElement().satisfies(row -> assertThat(fields(row))
            .containsEntry("action", "ADMIN_ACCESS_DENIED")
            .containsEntry("actor_oid", OID)
            .containsEntry("outcome", "FAILURE")
            .containsEntry("status", "403")
            .containsEntry("endpoint", "GET /admin/users"));
    }

    @Test
    void audit_event_rows_should_refuse_update_early_delete_and_truncate() throws Exception {
        signIn().andExpect(status().isOk());
        final long id = rowsFor(CORRELATION_ID).getLast().getId();

        assertThatThrownBy(() -> jdbc.update("update audit_event set outcome = 'FAILURE' where id = ?", id))
            .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("delete from audit_event where id = ?", id))
            .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.execute("truncate audit_event"))
            .hasMessageContaining("append-only");
        assertThat(auditEvents.findById(id)).isPresent();
    }

    @Test
    void audit_event_rows_past_six_years_should_be_deletable_by_a_purge() {
        final String target = "purge-" + java.util.UUID.randomUUID();
        jdbc.update("insert into audit_event (occurred_at, action, outcome, target) "
            + "values (now() - interval '2192 days', 'USER_SIGNED_IN', 'SUCCESS', ?)", target);

        assertThat(jdbc.update("delete from audit_event where target = ?", target)).isEqualTo(1);
    }

    @Test
    void an_admin_should_find_audit_events_by_actor_newest_first_and_the_search_is_not_audited()
        throws Exception {
        final String actor = java.util.UUID.randomUUID().toString();
        mockMvc.perform(post("/session").with(signedInAs(actor, "dee@example.com", "Dee Smith")))
            .andExpect(status().isOk());
        mockMvc.perform(delete("/applications/no-such-client").with(signedInAs(actor)))
            .andExpect(status().isNotFound());

        mockMvc.perform(adminGet("/admin/audit-events?actor=" + actor + "&size=10"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.events.length()").value(2))
            .andExpect(jsonPath("$.events[0].action").value("CONSUMER_APPLICATION_DELETED"))
            .andExpect(jsonPath("$.events[0].outcome").value("FAILURE"))
            .andExpect(jsonPath("$.events[0].status").value(404))
            .andExpect(jsonPath("$.events[0].target").value("no-such-client"))
            .andExpect(jsonPath("$.events[1].action").value("USER_SIGNED_IN"))
            .andExpect(jsonPath("$.page").value(0))
            .andExpect(jsonPath("$.size").value(10))
            .andExpect(jsonPath("$.hasMore").value(false));

        assertThat(auditEvents.findAll())
            .noneSatisfy(row -> assertThat(row.getEndpoint() + " " + row.getOutcome())
                .isEqualTo("GET /admin/audit-events SUCCESS"));
    }

    @Test
    void an_admin_search_should_be_refused_for_a_bad_window_page_size_or_outcome() throws Exception {
        mockMvc.perform(adminGet("/admin/audit-events?from=2024-01-01T00:00:00Z&to=2026-01-01T00:00:00Z"))
            .andExpect(status().isBadRequest());
        mockMvc.perform(adminGet("/admin/audit-events?size=500"))
            .andExpect(status().isBadRequest());
        mockMvc.perform(adminGet("/admin/audit-events?outcome=MAYBE"))
            .andExpect(status().isBadRequest());
        mockMvc.perform(adminGet("/admin/audit-events?from=yesterday"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void non_admin_should_not_read_the_audit_trail() throws Exception {
        mockMvc.perform(nonAdminGet("/admin/audit-events")).andExpect(status().isForbidden());
    }

    private void markRows() {
        lastSeenId = auditEvents.findAll().stream().mapToLong(AuditEventEntity::getId).max().orElse(0);
    }

    private List<AuditEventEntity> newRows() {
        return auditEvents.findAll().stream()
            .filter(row -> row.getId() > lastSeenId)
            .sorted(Comparator.comparing(AuditEventEntity::getId))
            .toList();
    }

    private static Map<String, String> fields(final AuditEventEntity row) {
        final Map<String, String> fields = new LinkedHashMap<>();
        fields.put("action", row.getAction());
        fields.put("outcome", row.getOutcome());
        fields.put("status", String.valueOf(row.getStatus()));
        fields.put("actor_oid", row.getActorOid());
        fields.put("target", row.getTarget());
        fields.put("endpoint", row.getEndpoint());
        fields.put("api", row.getApi());
        fields.put("correlation_id", row.getCorrelationId());
        fields.values().removeIf(java.util.Objects::isNull);
        return fields;
    }

    private List<AuditEventEntity> rowsFor(final String correlationId) {
        return auditEvents.findAll().stream()
            .filter(row -> correlationId.equals(row.getCorrelationId()))
            .sorted(Comparator.comparing(AuditEventEntity::getId))
            .toList();
    }

    private ResultActions signIn() throws Exception {
        return mockMvc.perform(post("/session")
            .header("X-Correlation-Id", CORRELATION_ID).with(signedInAs(OID, "joe@example.com", "Joe Bloggs")));
    }

    private static MockHttpServletRequestBuilder adminGet(final String uri) {
        return get(uri).with(jwt().jwt(token -> token.claim("oid", OID))
            .authorities(new SimpleGrantedAuthority("ROLE_amp_admin")));
    }


    /** A token from someone signed in who does not hold the role; the chain refuses it. */
    private static MockHttpServletRequestBuilder nonAdminGet(final String uri) {
        return get(uri).with(jwt());
    }

}
