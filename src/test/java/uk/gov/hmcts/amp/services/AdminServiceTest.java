package uk.gov.hmcts.amp.services;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.domain.AdminApplicationDetail;
import uk.gov.hmcts.amp.domain.AdminApplicationSummary;
import uk.gov.hmcts.amp.domain.AdminProductionRequestDetail;
import uk.gov.hmcts.amp.domain.AdminProductionRequestSummary;
import uk.gov.hmcts.amp.domain.AdminUserDetail;
import uk.gov.hmcts.amp.domain.AdminUserSummary;
import uk.gov.hmcts.amp.domain.EntraUser;
import uk.gov.hmcts.amp.entity.ApplicationApiEntity;
import uk.gov.hmcts.amp.entity.ApplicationEntity;
import uk.gov.hmcts.amp.entity.MarketplaceApiEntity;
import uk.gov.hmcts.amp.entity.ProductionRequestEntity;
import uk.gov.hmcts.amp.entity.UserEntity;
import uk.gov.hmcts.amp.repository.ApplicationApiRepository;
import uk.gov.hmcts.amp.repository.ApplicationApiRepository.ApplicationApiCount;
import uk.gov.hmcts.amp.repository.ApplicationRepository;
import uk.gov.hmcts.amp.repository.ApplicationRepository.UserApplicationCount;
import uk.gov.hmcts.amp.repository.MarketplaceApiRepository;
import uk.gov.hmcts.amp.repository.ProductionRequestRepository;
import uk.gov.hmcts.amp.repository.UserRepository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private ApplicationRepository applicationRepository;

    @Mock
    private ApplicationApiRepository applicationApiRepository;

    @Mock
    private ProductionRequestRepository productionRequestRepository;

    @Mock
    private MarketplaceApiRepository marketplaceApiRepository;

    @Mock
    private EntraUserDirectory directory;

    @InjectMocks
    private AdminService service;

    private final Map<String, EntraUser> people = new HashMap<>();

    @BeforeEach
    void entra_knows_whoever_the_test_names() {
        lenient().when(directory.find(anyString()))
            .thenAnswer(call -> Optional.ofNullable(people.get(call.<String>getArgument(0))));
        lenient().when(directory.findAll(anyCollection())).thenAnswer(call -> {
            final Map<String, EntraUser> found = new HashMap<>();
            call.<Collection<String>>getArgument(0).stream().filter(people::containsKey)
                .forEach(oid -> found.put(oid, people.get(oid)));
            return found;
        });
    }

    @Test
    void organisation_should_come_from_the_latest_production_request() {
        when(userRepository.findById(2L)).thenReturn(Optional.of(user(2L, "Grace", "Hopper")));
        when(applicationRepository.findByUserIdOrderByCreatedAtAsc(2L)).thenReturn(List.of());
        when(productionRequestRepository.findByUserIdOrderBySubmittedAtDesc(2L))
            .thenReturn(List.of(request("AMP-NEWER001", "Example Legal Ltd"), request("AMP-OLDER001", "Old Org")));

        final AdminUserDetail user = service.getUser(2L);

        assertThat(user.organisation()).isEqualTo("Example Legal Ltd");
        assertThat(user.productionRequests()).extracting(AdminUserDetail.ProductionRequest::reference)
            .containsExactly("AMP-NEWER001", "AMP-OLDER001");
    }

    @Test
    void organisation_should_be_null_without_a_production_request() {
        when(userRepository.findById(2L)).thenReturn(Optional.of(user(2L, "Grace", "Hopper")));
        when(applicationRepository.findByUserIdOrderByCreatedAtAsc(2L)).thenReturn(List.of());
        when(productionRequestRepository.findByUserIdOrderBySubmittedAtDesc(2L)).thenReturn(List.of());

        assertThat(service.getUser(2L).organisation()).isNull();
    }

    @Test
    void unknown_user_should_be_not_found() {
        when(userRepository.findById(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getUser(9L))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void request_list_should_keep_the_repositorys_order_and_carry_the_application_id() {
        final ProductionRequestEntity withApplication = request("AMP-OLDER001", "Example Legal Ltd");
        withApplication.setApplication(application(10L, "Case Viewer", user(2L, "Grace", "Hopper")));
        when(productionRequestRepository.findAllByOrderBySubmittedAtAsc())
            .thenReturn(List.of(withApplication, request("AMP-NEWER001", "Old Org")));

        final List<AdminProductionRequestSummary> requests = service.listProductionRequests();

        assertThat(requests).extracting(AdminProductionRequestSummary::reference)
            .containsExactly("AMP-OLDER001", "AMP-NEWER001");
        assertThat(requests).extracting(AdminProductionRequestSummary::applicationId).containsExactly(10L, null);
        assertThat(requests.get(0).organisation()).isEqualTo("Example Legal Ltd");
    }

    @Test
    void request_should_carry_who_asked_its_application_apis_and_answers() {
        final ProductionRequestEntity request = request("AMP-ABCD2345", "Northshire Police");
        request.setUser(user(2L, "Grace", "Hopper"));
        request.setApplication(application(10L, "Case Viewer", user(2L, "Grace", "Hopper")));
        request.setGoLiveDate(LocalDate.of(2026, 12, 1));
        request.setCallVolume("medium");
        request.setDataRequest("Daily hearing lists");
        request.setDataRecipients(List.of("own-team"));
        request.setApis(List.of("Court Schedule"));
        when(productionRequestRepository.findByReference("AMP-ABCD2345")).thenReturn(Optional.of(request));

        final AdminProductionRequestDetail detail = service.getProductionRequest("AMP-ABCD2345");

        assertThat(detail.requester()).isEqualTo(
            new AdminApplicationSummary.Owner(2L, "Grace Hopper", "grace@example.com"));
        assertThat(detail.applicationId()).isEqualTo(10L);
        assertThat(detail.apis()).containsExactly("Court Schedule");
        assertThat(detail.goLiveDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(detail.callVolume()).isEqualTo("medium");
        assertThat(detail.dataRecipients()).containsExactly("own-team");
    }

    @Test
    void request_whose_application_was_deleted_should_keep_the_apis_saved_with_it() {
        final ProductionRequestEntity request = request("AMP-ABCD2345", "Northshire Police");
        request.setApis(List.of("Court Schedule"));
        when(productionRequestRepository.findByReference("AMP-ABCD2345")).thenReturn(Optional.of(request));

        assertThat(service.getProductionRequest("AMP-ABCD2345").apis()).containsExactly("Court Schedule");
    }

    @Test
    void unknown_request_should_be_not_found() {
        when(productionRequestRepository.findByReference("AMP-NOTHERE1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getProductionRequest("AMP-NOTHERE1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void decided_request_should_name_the_admin_rather_than_their_object_id() {
        final ProductionRequestEntity request = request("AMP-ABCD2345", "Northshire Police");
        request.setStatus("APPROVED");
        request.setDecisionMessage("Approved for the APIs listed.");
        request.setDecidedBy("cccccccc-1111-2222-3333-444444444444");
        request.setDecidedAt(LocalDateTime.of(2026, 12, 8, 14, 2, 11));
        when(productionRequestRepository.findByReference("AMP-ABCD2345")).thenReturn(Optional.of(request));
        people.put("cccccccc-1111-2222-3333-444444444444",
            new EntraUser("cccccccc-1111-2222-3333-444444444444", "Ada Lovelace", "ada@example.com"));

        final AdminProductionRequestDetail detail = service.getProductionRequest("AMP-ABCD2345");

        assertThat(detail.status()).isEqualTo("APPROVED");
        assertThat(detail.decisionMessage()).isEqualTo("Approved for the APIs listed.");
        assertThat(detail.decidedBy()).isEqualTo("Ada Lovelace");
        assertThat(detail.decidedAt()).isEqualTo(LocalDateTime.of(2026, 12, 8, 14, 2, 11));
    }

    @Test
    void an_undecided_request_should_carry_no_decision_and_look_nobody_up() {
        when(productionRequestRepository.findByReference("AMP-ABCD2345"))
            .thenReturn(Optional.of(request("AMP-ABCD2345", "Northshire Police")));

        final AdminProductionRequestDetail detail = service.getProductionRequest("AMP-ABCD2345");

        assertThat(detail.decisionMessage()).isNull();
        assertThat(detail.decidedBy()).isNull();
        assertThat(detail.decidedAt()).isNull();
        verify(directory, never()).find(any());
    }

    private static ProductionRequestEntity request(final String reference, final String organisation) {
        final ProductionRequestEntity request = new ProductionRequestEntity();
        request.setReference(reference);
        request.setOrganisation(organisation);
        request.setApplicationName("Case Viewer");
        request.setStatus("SUBMITTED");
        request.setSubmittedAt(LocalDateTime.of(2026, 11, 2, 10, 0));
        return request;
    }

    @Test
    void listing_should_keep_the_repositorys_order_and_count_applications() {
        final UserEntity grace = user(2L, "Grace", "Hopper");
        final UserEntity ada = user(1L, "Ada", "Lovelace");
        when(userRepository.findByStatusOrderByCreatedAtDesc(UserEntity.ACTIVE)).thenReturn(List.of(grace, ada));
        when(applicationRepository.countByUser()).thenReturn(List.of(count(2L, 3)));

        final List<AdminUserSummary> users = service.listUsers();

        assertThat(users).extracting(AdminUserSummary::name).containsExactly("Grace Hopper", "Ada Lovelace");
        assertThat(users).extracting(AdminUserSummary::applicationCount).containsExactly(3L, 0L);
    }

    @Test
    void user_that_could_not_be_looked_up_should_be_listed_without_a_name() {
        final UserEntity gone = user(3L, "Cher", "Sarkisian");
        people.remove(gone.getEntraObjectId());
        when(userRepository.findByStatusOrderByCreatedAtDesc(UserEntity.ACTIVE)).thenReturn(List.of(gone));
        when(applicationRepository.countByUser()).thenReturn(List.of());

        final AdminUserSummary listed = service.listUsers().get(0);

        assertThat(listed.id()).isEqualTo(3L);
        assertThat(listed.name()).isNull();
        assertThat(listed.email()).isNull();
    }

    @Test
    void user_detail_should_take_the_name_and_email_from_entra() {
        when(userRepository.findById(2L)).thenReturn(Optional.of(user(2L, "Grace", "Hopper")));
        when(applicationRepository.findByUserIdOrderByCreatedAtAsc(2L)).thenReturn(List.of());
        when(productionRequestRepository.findByUserIdOrderBySubmittedAtDesc(2L)).thenReturn(List.of());

        final AdminUserDetail user = service.getUser(2L);

        assertThat(user.name()).isEqualTo("Grace Hopper");
        assertThat(user.email()).isEqualTo("grace@example.com");
    }

    private UserEntity user(final long id, final String first, final String last) {
        final String oid = String.format("%08d-1111-2222-3333-444444444444", id);
        people.put(oid, new EntraUser(oid, first + " " + last, first.toLowerCase(Locale.UK) + "@example.com"));
        final UserEntity user = new UserEntity();
        user.setId(id);
        user.setEntraObjectId(oid);
        user.setStatus(UserEntity.ACTIVE);
        user.setCreatedAt(LocalDateTime.of(2026, 10, 29, 10, 0));
        user.setLastLoginAt(LocalDateTime.of(2026, 11, 2, 10, 0));
        return user;
    }

    private static UserApplicationCount count(final long userId, final long total) {
        return new UserApplicationCount() {
            @Override
            public Long getUserId() {
                return userId;
            }

            @Override
            public long getTotal() {
                return total;
            }
        };
    }

    @Test
    void application_list_should_keep_the_repositorys_order_and_count_apis_and_requests() {
        final UserEntity grace = user(2L, "Grace", "Hopper");
        when(applicationRepository.findAllByOrderByCreatedAtDesc())
            .thenReturn(List.of(application(11L, "Listings", grace), application(10L, "Case Viewer", grace)));
        when(applicationApiRepository.countByApplication()).thenReturn(List.of(apiCount(10L, 2)));
        when(productionRequestRepository.findRequestedApplicationIds()).thenReturn(Set.of(10L));

        final List<AdminApplicationSummary> applications = service.listApplications();

        assertThat(applications).extracting(AdminApplicationSummary::name).containsExactly("Listings", "Case Viewer");
        assertThat(applications).extracting(AdminApplicationSummary::apiCount).containsExactly(0L, 2L);
        assertThat(applications).extracting(AdminApplicationSummary::productionRequested).containsExactly(false, true);
        assertThat(applications.get(0).owner()).isEqualTo(
            new AdminApplicationSummary.Owner(2L, "Grace Hopper", "grace@example.com"));
    }

    @Test
    void application_should_name_its_apis_and_carry_its_latest_request() {
        when(applicationRepository.findById(10L))
            .thenReturn(Optional.of(application(10L, "Case Viewer", user(2L, "Grace", "Hopper"))));
        when(applicationApiRepository.findByApplicationIdOrderBySubscribedAtAsc(10L))
            .thenReturn(List.of(subscription("slc"), subscription("gone")));
        when(marketplaceApiRepository.findAllById(any())).thenReturn(List.of(marketplaceApi("slc", "Court Schedule")));
        when(productionRequestRepository.findByApplicationIdOrderBySubmittedAtDesc(10L))
            .thenReturn(List.of(request("AMP-NEWER001", "Example Legal Ltd"), request("AMP-OLDER001", "Old Org")));

        final AdminApplicationDetail application = service.getApplication(10L);

        assertThat(application.clientId()).isEqualTo("client-10");
        assertThat(application.apis()).containsExactly("Court Schedule", "gone");
        assertThat(application.productionRequest().reference()).isEqualTo("AMP-NEWER001");
    }

    @Test
    void application_without_a_request_should_have_none() {
        when(applicationRepository.findById(10L))
            .thenReturn(Optional.of(application(10L, "Case Viewer", user(2L, "Grace", "Hopper"))));
        when(applicationApiRepository.findByApplicationIdOrderBySubscribedAtAsc(10L)).thenReturn(List.of());
        when(marketplaceApiRepository.findAllById(any())).thenReturn(List.of());
        when(productionRequestRepository.findByApplicationIdOrderBySubmittedAtDesc(10L)).thenReturn(List.of());

        final AdminApplicationDetail application = service.getApplication(10L);

        assertThat(application.apis()).isEmpty();
        assertThat(application.productionRequest()).isNull();
    }

    @Test
    void unknown_application_should_be_not_found() {
        when(applicationRepository.findById(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getApplication(9L))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    private static ApplicationEntity application(final long id, final String name, final UserEntity owner) {
        final ApplicationEntity application = new ApplicationEntity();
        application.setId(id);
        application.setName(name);
        application.setUser(owner);
        application.setClientId("client-" + id);
        application.setCreatedAt(LocalDateTime.of(2026, 10, 29, 10, 0));
        return application;
    }

    private static ApplicationApiEntity subscription(final String shortCode) {
        final ApplicationApiEntity api = new ApplicationApiEntity();
        api.setShortCode(shortCode);
        return api;
    }

    private static MarketplaceApiEntity marketplaceApi(final String shortCode, final String title) {
        final MarketplaceApiEntity api = new MarketplaceApiEntity();
        api.setShortCode(shortCode);
        api.setTitle(title);
        return api;
    }

    private static ApplicationApiCount apiCount(final long applicationId, final long total) {
        return new ApplicationApiCount() {
            @Override
            public Long getApplicationId() {
                return applicationId;
            }

            @Override
            public long getTotal() {
                return total;
            }
        };
    }
}
