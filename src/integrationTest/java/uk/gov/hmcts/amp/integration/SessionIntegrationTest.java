package uk.gov.hmcts.amp.integration;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import uk.gov.hmcts.amp.entity.ApplicationApiEntity;
import uk.gov.hmcts.amp.entity.ApplicationEntity;
import uk.gov.hmcts.amp.entity.UserEntity;
import uk.gov.hmcts.amp.repository.ApplicationApiRepository;
import uk.gov.hmcts.amp.repository.ApplicationRepository;
import uk.gov.hmcts.amp.repository.UserRepository;

import java.time.LocalDateTime;
import org.springframework.test.web.servlet.ResultActions;

import static uk.gov.hmcts.amp.integration.SignedIn.signedInAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ContextConfiguration(initializers = TestContainersInitialise.class)
class SessionIntegrationTest {

    private static final String OID = "aaaaaaaa-1111-2222-3333-444444444444";
    private static final String OTHER_OID = "bbbbbbbb-1111-2222-3333-444444444444";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationApiRepository applicationApis;

    @Autowired
    private ApplicationRepository applications;

    @Autowired
    private UserRepository users;

    @BeforeEach
    void startWithNoUsers() {
        applicationApis.deleteAll();
        applications.deleteAll();
        users.deleteAll();
    }

    @Test
    void first_sign_in_should_create_an_active_user() throws Exception {
        signIn(OID, "{\"email\":\"Joe@Example.com\",\"name\":\"Joe Bloggs\"}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").isNumber())
            .andExpect(jsonPath("$.entraObjectId").value(OID))
            .andExpect(jsonPath("$.email").value("Joe@Example.com"))
            .andExpect(jsonPath("$.name").value("Joe Bloggs"))
            .andExpect(jsonPath("$.userReference").value(org.hamcrest.Matchers.matchesPattern("user\\d{3,}")))
            .andExpect(jsonPath("$.status").value("ACTIVE"))
            .andExpect(jsonPath("$.createdAt").isNotEmpty())
            .andExpect(jsonPath("$.lastLoginAt").isNotEmpty());

        assertThat(users()).isEqualTo(1);
    }

    @Test
    void signing_in_again_should_update_the_same_user_from_entra() throws Exception {
        final String first = signIn(OID, "{\"email\":\"joe@example.com\",\"name\":\"Joe\"}")
            .andReturn().getResponse().getContentAsString();

        signIn(OID.toUpperCase(), "{\"email\":\"joe@example.com\",\"name\":\"Joseph Bloggs\"}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(idIn(first)))
            .andExpect(jsonPath("$.name").value("Joseph Bloggs"));

        assertThat(users()).isEqualTo(1);
    }

    @Test
    void an_account_recreated_in_entra_should_be_a_new_user() throws Exception {
        String before = signIn(OID, "{\"email\":\"joe@example.com\"}")
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();

        String after = signIn(OTHER_OID, "{\"email\":\"joe@example.com\"}")
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();

        assertThat(JsonPath.<Integer>read(after, "$.id")).isNotEqualTo(JsonPath.<Integer>read(before, "$.id"));
        assertThat(users()).isEqualTo(2);
    }

    @Test
    void an_inactive_user_should_be_refused() throws Exception {
        signIn(OID, "{\"email\":\"joe@example.com\"}").andExpect(status().isOk());
        final UserEntity user = users.findByEntraObjectId(OID).orElseThrow();
        user.setStatus("SUSPENDED");
        users.saveAndFlush(user);

        signIn(OID, "{\"email\":\"joe@example.com\"}").andExpect(status().isForbidden());
    }

    @Test
    void an_object_id_that_is_not_a_guid_should_be_refused() throws Exception {
        signIn("not-an-oid", "{\"email\":\"joe@example.com\"}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("Not a valid Entra object id."));
    }

    @Test
    void token_without_an_email_should_still_sign_in() throws Exception {
        signIn(OID, "{\"name\":\"Joe\"}")
            .andExpect(status().isOk());

        assertThat(users()).isEqualTo(1);
    }

    @Test
    void signing_in_without_a_token_should_be_refused() throws Exception {
        mockMvc.perform(post("/session").contentType(MediaType.APPLICATION_JSON)
                .content("{\"objectId\":\"" + OID + "\",\"email\":\"joe@example.com\"}"))
            .andExpect(status().isUnauthorized());

        assertThat(users()).isZero();
    }

    @Test
    void request_body_should_not_change_which_user_is_signed_in() throws Exception {
        signIn(OTHER_OID, "{\"email\":\"victim@example.com\"}").andExpect(status().isOk());

        mockMvc.perform(post("/session").with(signedInAs(OID, "attacker@example.com", "Attacker"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"objectId\":\"" + OID + "\",\"email\":\"victim@example.com\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.email").value("attacker@example.com"));

        assertThat(users()).isEqualTo(2);
    }

    @Test
    void the_same_api_should_not_be_subscribed_twice_and_deleting_an_application_removes_its_apis() throws Exception {
        signIn(OID, "{\"email\":\"joe@example.com\"}").andExpect(status().isOk());
        final UserEntity owner = users.findByEntraObjectId(OID).orElseThrow();
        final ApplicationEntity application = applications.saveAndFlush(application(owner));
        applicationApis.saveAndFlush(api(application, "amp-user001-case-viewer-slc"));

        assertThat(rejected(() -> applicationApis.saveAndFlush(
            api(application, "amp-user001-case-viewer-slc-2")))).isTrue();

        applications.delete(application);
        applications.flush();
        assertThat(applicationApis.count()).isZero();
    }

    private ResultActions signIn(final String oid, final String claims) throws Exception {
        return mockMvc.perform(post("/session").with(signedInAs(oid, claim(claims, "email"), claim(claims, "name"))));
    }

    private static String claim(final String claims, final String name) {
        final java.util.regex.Matcher found = java.util.regex.Pattern.compile("\"" + name + "\":\"([^\"]*)\"")
            .matcher(claims);
        return found.find() ? found.group(1) : null;
    }

    private int users() {
        return (int) users.count();
    }

    private static long idIn(final String json) {
        return Long.parseLong(json.replaceAll(".*\"id\":(\\d+).*", "$1"));
    }

    private static boolean rejected(final Runnable insert) {
        try {
            insert.run();
            return false;
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            return true;
        }
    }

    private ApplicationEntity application(final UserEntity owner) {
        final ApplicationEntity application = new ApplicationEntity();
        application.setUser(owner);
        application.setName("Case viewer");
        application.setAppname("case-viewer");
        application.setClientId("client-1");
        application.setObjectId("object-1");
        application.setSecretHint("Uc6");
        application.setSecretKeyId("key-1");
        application.setSecretExpiresAt(LocalDateTime.now());
        application.setCreatedAt(LocalDateTime.now());
        return application;
    }

    private ApplicationApiEntity api(final ApplicationEntity application, final String subscriptionName) {
        final ApplicationApiEntity api = new ApplicationApiEntity();
        api.setApplication(application);
        api.setShortCode("slc");
        api.setProductId("cp-crime-schedulingandlisting-courtschedule");
        api.setSubscriptionName(subscriptionName);
        api.setKeyHint("abc");
        api.setSubscribedAt(LocalDateTime.now());
        return api;
    }

}
