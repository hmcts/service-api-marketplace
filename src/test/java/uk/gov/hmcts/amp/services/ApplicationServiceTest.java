package uk.gov.hmcts.amp.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.config.EntraProperties;
import uk.gov.hmcts.amp.domain.AppRegistration;
import uk.gov.hmcts.amp.domain.ApiGrant;
import uk.gov.hmcts.amp.domain.ApplicationRequest;
import uk.gov.hmcts.amp.domain.ApplicationResponse;
import uk.gov.hmcts.amp.domain.SubscriptionKey;
import uk.gov.hmcts.amp.entity.ApplicationApiEntity;
import uk.gov.hmcts.amp.entity.ApplicationEntity;
import uk.gov.hmcts.amp.entity.MarketplaceApiEntity;
import uk.gov.hmcts.amp.entity.UserEntity;
import uk.gov.hmcts.amp.repository.ApplicationApiRepository;
import uk.gov.hmcts.amp.repository.MarketplaceApiRepository;
import uk.gov.hmcts.amp.repository.ApplicationRepository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ApplicationServiceTest {

    private static final String OID = "aaaaaaaa-1111-2222-3333-444444444444";
    private static final String CLIENT_ID = "22222222-2222-2222-2222-222222222222";
    private static final Instant NOW = Instant.parse("2026-10-15T12:00:00Z");
    private static final OffsetDateTime NOW_UTC = NOW.atOffset(ZoneOffset.UTC);
    private static final String TENANT_ID = "d44f885c-4fac-47bf-afde-d7d861ec4d7b";
    private static final String RESOURCE_APP_ID = "99999999-9999-9999-9999-999999999999";
    private static final String SUBSCRIPTION = "amp-user001-case-viewer-slc";

    @Mock
    private ApplicationRepository applications;

    @Mock
    private UserService users;

    @Mock
    private EntraAppRegistrationService registrations;

    @Mock
    private MarketplaceApiRepository apis;

    @Mock
    private ClockService clockService;

    @Mock
    private ApplicationApiRepository applicationApis;

    @Mock
    private ApimSubscriptionKeyService subscriptionKeys;

    @Spy
    private EntraProperties entra = new EntraProperties(TENANT_ID, "an-onboarding-app", "a-secret",
        Map.of("slc", RESOURCE_APP_ID), 1, 1);

    @InjectMocks
    private ApplicationService service;

    @Test
    void listing_should_return_only_what_the_caller_owns() {
        when(users.requireSignedIn(OID)).thenReturn(signedIn());
        when(applications.findByUserIdOrderByCreatedAtAsc(1L)).thenReturn(List.of());

        assertThat(service.list(OID)).isEmpty();
    }

    @Test
    void reading_your_own_application_should_return_it_without_the_secret() {
        UserEntity user = signedIn();
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(owned(user)));

        assertThat(service.get(OID, CLIENT_ID).clientSecret()).isNull();
        assertThat(service.get(OID, CLIENT_ID).appname()).isEqualTo("case-viewer");
    }

    @Test
    void listing_and_reading_should_carry_the_tenant_the_application_is_registered_in() {
        UserEntity user = signedIn();
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(applications.findByUserIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(owned(user)));
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(owned(user)));

        assertThat(service.list(OID)).singleElement().extracting("tenantId").isEqualTo(TENANT_ID);
        assertThat(service.get(OID, CLIENT_ID).tenantId()).isEqualTo(TENANT_ID);
    }

    @Test
    void creating_should_carry_the_tenant_alongside_the_secret() {
        givenCreateReaches(registered("the-secret", null));
        when(applications.saveAndFlush(any())).thenAnswer(saved -> saved.getArgument(0));

        assertThat(service.create(OID, new ApplicationRequest("Case Viewer", List.of())).tenantId())
            .isEqualTo(TENANT_ID);
    }

    @Test
    void regenerating_a_secret_should_return_it_once_and_record_the_new_hint_and_expiry() {
        UserEntity user = signedIn();
        ApplicationEntity application = owned(user);
        application.setSecretHint("old");
        application.setSecretKeyId("key-0");
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(clockService.nowOffsetUTC()).thenReturn(NOW_UTC);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(application));
        when(registrations.regenerateSecret(CLIENT_ID, "key-0"))
            .thenReturn(registered("Uc6Q~brand-new", OffsetDateTime.parse("2028-11-26T10:15:30Z")));
        when(applications.saveAndFlush(any())).thenAnswer(saved -> saved.getArgument(0));

        ApplicationResponse response = service.regenerateSecret(OID, CLIENT_ID);

        assertThat(response.clientSecret()).isEqualTo("Uc6Q~brand-new");
        assertThat(response.secretHint()).isEqualTo("Uc6");
        assertThat(response.secretExpiresAt()).isEqualTo(LocalDateTime.parse("2028-11-26T10:15:30"));
        assertThat(application.getSecretKeyId()).isEqualTo("key-1");
    }

    @Test
    void regenerating_a_secret_should_leave_the_client_id_alone() {
        UserEntity user = signedIn();
        ApplicationEntity application = owned(user);
        application.setSecretKeyId("key-0");
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(clockService.nowOffsetUTC()).thenReturn(NOW_UTC);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(application));
        when(registrations.regenerateSecret(CLIENT_ID, "key-0")).thenReturn(registered("Uc6Q~brand-new", null));
        when(applications.saveAndFlush(any())).thenAnswer(saved -> saved.getArgument(0));

        assertThat(service.regenerateSecret(OID, CLIENT_ID).clientId()).isEqualTo(CLIENT_ID);
        assertThat(application.getClientId()).isEqualTo(CLIENT_ID);
    }

    @Test
    void regenerating_a_secret_on_someone_elses_application_should_not_reach_entra() {
        UserEntity caller = signedIn();
        UserEntity owner = new UserEntity();
        owner.setId(2L);
        when(users.requireSignedIn(OID)).thenReturn(caller);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(owned(owner)));

        assertThatThrownBy(() -> service.regenerateSecret(OID, CLIENT_ID))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("No application with client id");

        verify(registrations, never()).regenerateSecret(any(), any());
    }

    @Test
    void secret_entra_refuses_to_replace_should_leave_the_row_as_it_was() {
        UserEntity user = signedIn();
        ApplicationEntity application = owned(user);
        application.setSecretHint("old");
        application.setSecretKeyId("key-0");
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(application));
        when(registrations.regenerateSecret(CLIENT_ID, "key-0"))
            .thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Entra said no."));

        assertThatThrownBy(() -> service.regenerateSecret(OID, CLIENT_ID))
            .isInstanceOf(ResponseStatusException.class);

        assertThat(application.getSecretHint()).isEqualTo("old");
        assertThat(application.getSecretKeyId()).isEqualTo("key-0");
        verify(applications, never()).saveAndFlush(any());
    }

    @Test
    void granting_access_should_resolve_the_resource_app_and_role_from_the_short_code() {
        UserEntity user = signedIn();
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(owned(user)));
        when(apis.findById("slc")).thenReturn(Optional.of(api("slc", "app.read")));

        service.grantAccess(OID, CLIENT_ID, "slc");

        // The caller names the API; the audience and the role are ours to decide.
        verify(registrations).grantApiAccess(CLIENT_ID, RESOURCE_APP_ID, "app.read");
    }

    @Test
    void reading_should_list_the_subscribed_apis_in_the_order_they_were_subscribed() {
        UserEntity user = signedIn();
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(owned(user)));
        when(apis.findAll()).thenReturn(List.of(titled("slc", "Scheduling and Listing")));
        when(applicationApis.findByApplicationIdOrderBySubscribedAtAsc(10L))
            .thenReturn(List.of(subscribed("slc", null), subscribed("pcd", null)));

        ApplicationResponse read = service.get(OID, CLIENT_ID);

        assertThat(read.apis()).extracting("shortCode", "title", "productId", "subscriptionName")
            .containsExactly(
                tuple("slc", "Scheduling and Listing", "product-slc", "amp-user001-case-viewer-slc"),
                tuple("pcd", "pcd", "product-pcd", "amp-user001-case-viewer-pcd"));
        assertThat(read.apis().getFirst().subscribedAt()).isEqualTo(LocalDateTime.of(2026, 10, 15, 12, 0));
    }

    @Test
    void access_should_count_as_granted_only_once_every_subscribed_api_has_its_role() {
        UserEntity user = signedIn();
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(applications.findByUserIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(owned(user)));
        LocalDateTime granted = LocalDateTime.of(2026, 10, 15, 12, 5);

        when(applicationApis.findByApplicationIdOrderBySubscribedAtAsc(10L))
            .thenReturn(List.of(subscribed("slc", granted), subscribed("pcd", null)));
        assertThat(service.list(OID)).singleElement().extracting("accessGranted").isEqualTo(false);

        when(applicationApis.findByApplicationIdOrderBySubscribedAtAsc(10L))
            .thenReturn(List.of(subscribed("slc", granted), subscribed("pcd", granted)));
        assertThat(service.list(OID)).singleElement().extracting("accessGranted").isEqualTo(true);
    }

    @Test
    void granting_access_should_record_when_the_role_was_granted() {
        UserEntity user = signedIn();
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(owned(user)));
        when(apis.findById("slc")).thenReturn(Optional.of(api("slc", "app.read")));
        when(clockService.now()).thenReturn(NOW);
        ApplicationApiEntity row = subscribed("slc", null);
        when(applicationApis.findByApplicationIdAndShortCode(10L, "slc")).thenReturn(Optional.of(row));

        service.grantAccess(OID, CLIENT_ID, "slc");

        assertThat(row.getRoleGrantedAt()).isEqualTo(LocalDateTime.of(2026, 10, 15, 12, 0));
        verify(applicationApis).save(row);
    }

    @Test
    void revoking_access_should_clear_when_the_role_was_granted() {
        UserEntity user = signedIn();
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(owned(user)));
        when(apis.findById("slc")).thenReturn(Optional.of(api("slc", "app.read")));
        ApplicationApiEntity row = subscribed("slc", LocalDateTime.of(2026, 10, 15, 12, 5));
        when(applicationApis.findByApplicationIdAndShortCode(10L, "slc")).thenReturn(Optional.of(row));

        service.revokeAccess(OID, CLIENT_ID, "slc");

        assertThat(row.getRoleGrantedAt()).isNull();
        verify(applicationApis).save(row);
    }

    @Test
    void granting_access_should_succeed_when_the_role_is_held_but_its_row_cannot_be_written() {
        UserEntity user = signedIn();
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(owned(user)));
        when(apis.findById("slc")).thenReturn(Optional.of(api("slc", "app.read")));
        when(clockService.now()).thenReturn(NOW);
        when(applicationApis.findByApplicationIdAndShortCode(10L, "slc"))
            .thenReturn(Optional.of(subscribed("slc", null)));
        doThrow(new IllegalStateException("database unavailable")).when(applicationApis).save(any());

        service.grantAccess(OID, CLIENT_ID, "slc");

        verify(registrations).grantApiAccess(CLIENT_ID, RESOURCE_APP_ID, "app.read");
    }

    private static MarketplaceApiEntity titled(final String shortCode, final String title) {
        MarketplaceApiEntity entity = api(shortCode, "app.read");
        entity.setTitle(title);
        return entity;
    }

    private static ApplicationApiEntity subscribed(final String shortCode, final LocalDateTime roleGrantedAt) {
        ApplicationApiEntity row = new ApplicationApiEntity();
        row.setShortCode(shortCode);
        row.setProductId("product-" + shortCode);
        row.setSubscriptionName("amp-user001-case-viewer-" + shortCode);
        row.setSubscribedAt(LocalDateTime.of(2026, 10, 15, 12, 0));
        row.setRoleGrantedAt(roleGrantedAt);
        return row;
    }

    @Test
    void revoking_access_should_resolve_the_resource_app_and_role_from_the_short_code() {
        UserEntity user = signedIn();
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(owned(user)));
        when(apis.findById("slc")).thenReturn(Optional.of(api("slc", "app.read")));

        service.revokeAccess(OID, CLIENT_ID, "slc");

        verify(registrations).revokeApiAccess(CLIENT_ID, RESOURCE_APP_ID, "app.read");
    }

    @Test
    void revoking_a_role_on_someone_elses_application_should_not_reach_entra() {
        UserEntity caller = signedIn();
        UserEntity owner = new UserEntity();
        owner.setId(2L);
        when(users.requireSignedIn(OID)).thenReturn(caller);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(owned(owner)));

        assertThatThrownBy(() -> service.revokeAccess(OID, CLIENT_ID, "slc"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("No application with client id");

        verify(registrations, never()).revokeApiAccess(any(), any(), any());
    }

    @Test
    void granting_access_to_an_api_with_no_resource_app_here_should_not_reach_entra() {
        UserEntity user = signedIn();
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(owned(user)));
        when(apis.findById("rcc")).thenReturn(Optional.of(api("rcc", "app.read")));

        assertThatThrownBy(() -> service.grantAccess(OID, CLIENT_ID, "rcc"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        verify(registrations, never()).grantApiAccess(any(), any(), any());
    }

    @Test
    void granting_a_role_on_someone_elses_application_should_not_reach_entra() {
        UserEntity caller = signedIn();
        UserEntity owner = new UserEntity();
        owner.setId(2L);
        when(users.requireSignedIn(OID)).thenReturn(caller);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(owned(owner)));

        assertThatThrownBy(() -> service.grantAccess(OID, CLIENT_ID, "slc"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("No application with client id");

        verify(registrations, never()).grantApiAccess(any(), any(), any());
    }

    @Test
    void registration_that_cannot_be_recorded_should_be_taken_back_out_of_entra() {
        AppRegistration registration = registered("the-secret", null);
        givenCreateReaches(registration);
        RuntimeException couldNotSave = new IllegalStateException("duplicate key");
        when(applications.saveAndFlush(any())).thenThrow(couldNotSave);

        assertThatThrownBy(() -> service.create(OID, new ApplicationRequest("Case Viewer", List.of())))
            .isSameAs(couldNotSave);

        verify(registrations).deleteRegistered(registration);
    }

    @Test
    void failed_rollback_should_be_suppressed_so_the_original_failure_still_surfaces() {
        AppRegistration registration = registered("the-secret", null);
        givenCreateReaches(registration);
        RuntimeException couldNotSave = new IllegalStateException("duplicate key");
        RuntimeException couldNotDelete = new IllegalStateException("entra unreachable");
        when(applications.saveAndFlush(any())).thenThrow(couldNotSave);
        doThrow(couldNotDelete).when(registrations).deleteRegistered(registration);

        assertThatThrownBy(() -> service.create(OID, new ApplicationRequest("Case Viewer", List.of())))
            .isSameAs(couldNotSave)
            .hasSuppressedException(couldNotDelete);
    }

    @Test
    void registration_without_a_secret_should_be_recorded_with_an_empty_hint() {
        givenCreateReaches(registered(null, null));
        when(applications.saveAndFlush(any())).thenAnswer(saved -> saved.getArgument(0));

        service.create(OID, new ApplicationRequest("Case Viewer", List.of()));

        assertThat(recorded().getSecretHint()).isEmpty();
    }

    @Test
    void an_expiry_from_entra_should_be_recorded_in_preference_to_the_two_year_default() {
        OffsetDateTime fromEntra = OffsetDateTime.parse("2027-01-31T09:30:00Z");
        givenCreateReaches(registered("the-secret", fromEntra));
        when(applications.saveAndFlush(any())).thenAnswer(saved -> saved.getArgument(0));

        service.create(OID, new ApplicationRequest("Case Viewer", List.of()));

        assertThat(recorded().getSecretExpiresAt()).isEqualTo(LocalDateTime.of(2027, 1, 31, 9, 30));
        assertThat(recorded().getSecretHint()).isEqualTo("the");
    }

    @Test
    void no_expiry_from_entra_should_fall_back_to_two_years_from_now() {
        givenCreateReaches(registered("the-secret", null));
        when(applications.saveAndFlush(any())).thenAnswer(saved -> saved.getArgument(0));

        service.create(OID, new ApplicationRequest("Case Viewer", List.of()));

        assertThat(recorded().getSecretExpiresAt()).isEqualTo(LocalDateTime.of(2028, 10, 15, 12, 0));
    }

    @Test
    void the_entra_display_name_should_carry_the_user_reference_and_the_appname() {
        givenCreateReaches(registered("the-secret", null));
        when(applications.saveAndFlush(any())).thenAnswer(saved -> saved.getArgument(0));

        when(apis.findById("slc")).thenReturn(Optional.of(api("slc", "app.read")));

        service.create(OID, new ApplicationRequest("Case Viewer", List.of("slc")));

        verify(registrations).register("amp-user001-case-viewer",
            List.of(new ApiGrant("slc", RESOURCE_APP_ID, "app.read")));
    }

    private static MarketplaceApiEntity api(final String shortCode, final String role) {
        MarketplaceApiEntity entity = new MarketplaceApiEntity();
        entity.setShortCode(shortCode);
        entity.setRole(role);
        return entity;
    }

    @Test
    void subscribing_should_record_the_new_subscription_and_return_its_key() {
        givenSubscribeReaches();
        when(subscriptionKeys.find(OID, SUBSCRIPTION)).thenReturn(Optional.empty());
        when(subscriptionKeys.create(OID, SUBSCRIPTION, "slc-product")).thenReturn(issued());

        assertThat(service.subscribe(OID, CLIENT_ID, "slc").subscriptionKey()).isEqualTo("primary-key");

        verify(applicationApis).saveAndFlush(any());
    }

    @Test
    void subscription_that_cannot_be_recorded_should_be_removed_from_apim() {
        givenSubscribeReaches();
        when(subscriptionKeys.find(OID, SUBSCRIPTION)).thenReturn(Optional.empty());
        when(subscriptionKeys.create(OID, SUBSCRIPTION, "slc-product")).thenReturn(issued());
        RuntimeException couldNotSave = new IllegalStateException("database unavailable");
        when(applicationApis.saveAndFlush(any())).thenThrow(couldNotSave);

        assertThatThrownBy(() -> service.subscribe(OID, CLIENT_ID, "slc")).isSameAs(couldNotSave);

        verify(subscriptionKeys).delete(OID, SUBSCRIPTION);
    }

    @Test
    void failed_removal_from_apim_should_be_suppressed_so_the_original_failure_still_surfaces() {
        givenSubscribeReaches();
        when(subscriptionKeys.find(OID, SUBSCRIPTION)).thenReturn(Optional.empty());
        when(subscriptionKeys.create(OID, SUBSCRIPTION, "slc-product")).thenReturn(issued());
        RuntimeException couldNotSave = new IllegalStateException("database unavailable");
        RuntimeException couldNotDelete = new IllegalStateException("apim unreachable");
        when(applicationApis.saveAndFlush(any())).thenThrow(couldNotSave);
        doThrow(couldNotDelete).when(subscriptionKeys).delete(OID, SUBSCRIPTION);

        assertThatThrownBy(() -> service.subscribe(OID, CLIENT_ID, "slc"))
            .isSameAs(couldNotSave)
            .hasSuppressedException(couldNotDelete);
    }

    @Test
    void subscription_left_in_apim_without_a_row_should_be_recorded_rather_than_refused() {
        givenSubscribeReaches();
        when(subscriptionKeys.find(OID, SUBSCRIPTION)).thenReturn(Optional.of(issued()));

        assertThat(service.subscribe(OID, CLIENT_ID, "slc").subscriptionKey()).isEqualTo("primary-key");

        verify(subscriptionKeys, never()).create(any(), any(), any());
        verify(applicationApis).saveAndFlush(any());
    }

    @Test
    void subscription_in_apim_for_another_product_should_not_be_taken_over() {
        givenSubscribeReaches();
        when(subscriptionKeys.find(OID, SUBSCRIPTION)).thenReturn(Optional.of(
            new SubscriptionKey(SUBSCRIPTION, SUBSCRIPTION, null, "another-product", "active", "other", null)));
        when(subscriptionKeys.create(OID, SUBSCRIPTION, "slc-product"))
            .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "already exists"));

        assertThatThrownBy(() -> service.subscribe(OID, CLIENT_ID, "slc"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(applicationApis, never()).saveAndFlush(any());
    }

    @Test
    void subscribing_twice_at_once_should_conflict_without_removing_the_key_the_other_recorded() {
        givenSubscribeReaches();
        when(subscriptionKeys.find(OID, SUBSCRIPTION)).thenReturn(Optional.empty());
        when(subscriptionKeys.create(OID, SUBSCRIPTION, "slc-product")).thenReturn(issued());
        when(applicationApis.saveAndFlush(any())).thenThrow(new IllegalStateException("duplicate key"));
        when(applicationApis.findBySubscriptionName(SUBSCRIPTION)).thenReturn(Optional.of(new ApplicationApiEntity()));

        assertThatThrownBy(() -> service.subscribe(OID, CLIENT_ID, "slc"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(subscriptionKeys, never()).delete(any(), any());
    }

    private void givenSubscribeReaches() {
        UserEntity user = signedIn();
        when(users.requireSignedIn(OID)).thenReturn(user);
        when(applications.findByClientId(CLIENT_ID)).thenReturn(Optional.of(owned(user)));
        MarketplaceApiEntity slc = new MarketplaceApiEntity();
        slc.setShortCode("slc");
        slc.setProductId("slc-product");
        slc.setTitle("Court schedule");
        when(apis.findById("slc")).thenReturn(Optional.of(slc));
        lenient().when(clockService.now()).thenReturn(NOW);
    }

    private static SubscriptionKey issued() {
        return new SubscriptionKey(SUBSCRIPTION, SUBSCRIPTION, null, "slc-product", "active", "primary-key", "second");
    }

    private UserEntity signedIn() {
        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setEntraObjectId(OID);
        return user;
    }

    private ApplicationEntity owned(final UserEntity user) {
        ApplicationEntity application = new ApplicationEntity();
        application.setId(10L);
        application.setUser(user);
        application.setClientId(CLIENT_ID);
        application.setName("Case Viewer");
        application.setAppname("case-viewer");
        return application;
    }

    private AppRegistration registered(final String secret, final OffsetDateTime expiresAt) {
        return AppRegistration.registered("object-1", CLIENT_ID, secret, "key-1", List.of(), expiresAt);
    }

    private void givenCreateReaches(final AppRegistration registration) {
        when(users.requireSignedIn(OID)).thenReturn(signedIn());
        when(applications.existsByUserIdAndAppname(1L, "case-viewer")).thenReturn(false);
        when(clockService.now()).thenReturn(NOW);
        when(registrations.register(any(), any())).thenReturn(registration);
    }

    private ApplicationEntity recorded() {
        ArgumentCaptor<ApplicationEntity> saved = ArgumentCaptor.forClass(ApplicationEntity.class);
        verify(applications).saveAndFlush(saved.capture());
        return saved.getValue();
    }
}
