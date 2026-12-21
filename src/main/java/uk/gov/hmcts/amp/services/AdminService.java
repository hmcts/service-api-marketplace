package uk.gov.hmcts.amp.services;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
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

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AdminService {

    private final UserRepository userRepository;
    private final ApplicationRepository applicationRepository;
    private final ApplicationApiRepository applicationApiRepository;
    private final ProductionRequestRepository productionRequestRepository;
    private final MarketplaceApiRepository marketplaceApiRepository;
    private final EntraUserDirectory directory;

    public AdminUserDetail getUser(final long userId) {
        final UserEntity user = userRepository.findById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No user " + userId + "."));
        final List<AdminUserDetail.Application> applications =
            applicationRepository.findByUserIdOrderByCreatedAtAsc(user.getId()).stream()
                .map(application -> new AdminUserDetail.Application(application.getName(),
                    applicationApiRepository.countByApplicationId(application.getId()),
                    application.getCreatedAt()))
                .toList();
        final List<ProductionRequestEntity> requests =
            productionRequestRepository.findByUserIdOrderBySubmittedAtDesc(user.getId());
        final EntraUser person = directory.find(user.getEntraObjectId()).orElse(null);
        return new AdminUserDetail(user.getId(), person == null ? null : person.name(),
            person == null ? null : person.email(), user.getStatus(), user.getCreatedAt(), user.getLastLoginAt(),
            requests.isEmpty() ? null : requests.get(0).getOrganisation(), applications,
            requests.stream().map(request -> new AdminUserDetail.ProductionRequest(request.getReference(),
                request.getApplicationName(), request.getStatus(), request.getSubmittedAt())).toList());
    }

    public List<AdminUserSummary> listUsers() {
        final Map<Long, Long> applications = applicationRepository.countByUser().stream()
            .collect(Collectors.toMap(UserApplicationCount::getUserId, UserApplicationCount::getTotal));
        final List<UserEntity> users = userRepository.findByStatusOrderByCreatedAtDesc(UserEntity.ACTIVE);
        final Map<String, EntraUser> people =
            directory.findAll(users.stream().map(UserEntity::getEntraObjectId).toList());
        return users.stream()
            .map(user -> AdminUserSummary.from(user, people.get(user.getEntraObjectId()),
                applications.getOrDefault(user.getId(), 0L)))
            .toList();
    }

    public List<AdminApplicationSummary> listApplications() {
        final Map<Long, Long> apis = applicationApiRepository.countByApplication().stream()
            .collect(Collectors.toMap(ApplicationApiCount::getApplicationId, ApplicationApiCount::getTotal));
        final Set<Long> requested = productionRequestRepository.findRequestedApplicationIds();
        final List<ApplicationEntity> applications = applicationRepository.findAllByOrderByCreatedAtDesc();
        final Map<String, EntraUser> people = directory.findAll(applications.stream()
            .map(ApplicationEntity::getUser).filter(Objects::nonNull).map(UserEntity::getEntraObjectId).toList());
        return applications.stream()
            .map(application -> new AdminApplicationSummary(application.getId(), application.getName(),
                ownerOf(application.getUser(), people), apis.getOrDefault(application.getId(), 0L),
                application.getCreatedAt(), requested.contains(application.getId())))
            .toList();
    }

    public AdminApplicationDetail getApplication(final long applicationId) {
        final ApplicationEntity application = applicationRepository.findById(applicationId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "No application " + applicationId + "."));
        final AdminUserDetail.ProductionRequest latest =
            productionRequestRepository.findByApplicationIdOrderBySubmittedAtDesc(applicationId).stream()
                .findFirst()
                .map(request -> new AdminUserDetail.ProductionRequest(request.getReference(),
                    request.getApplicationName(), request.getStatus(), request.getSubmittedAt()))
                .orElse(null);
        return new AdminApplicationDetail(application.getId(), application.getName(), application.getClientId(),
            application.getCreatedAt(), ownerOf(application.getUser()), apiTitles(applicationId), latest);
    }

    public List<AdminProductionRequestSummary> listProductionRequests() {
        return productionRequestRepository.findAllByOrderBySubmittedAtAsc().stream()
            .map(request -> new AdminProductionRequestSummary(request.getReference(),
                request.getApplication() == null ? null : request.getApplication().getId(),
                request.getApplicationName(), request.getOrganisation(), request.getSubmittedAt(),
                request.getStatus()))
            .toList();
    }

    public AdminProductionRequestDetail getProductionRequest(final String reference) {
        final ProductionRequestEntity request = productionRequestRepository.findByReference(reference)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No request " + reference + "."));
        final ApplicationEntity application = request.getApplication();
        final UserEntity user = request.getUser();
        return new AdminProductionRequestDetail(request.getReference(), request.getStatus(),
            request.getSubmittedAt(),
            ownerOf(user), request.getOrganisation(), application == null ? null : application.getId(),
            request.getApplicationName(), request.getApis(),
            request.getGoLiveDate(), request.getCallVolume(), request.getDataRequest(),
            request.getProposedOutputs(), request.getOrganisationType(), request.getDataRecipients(),
            request.getDataRecipientsExplanation(), request.getDataCombined(),
            request.getDataCombinedDescription(), request.getDecisionMessage(),
            whoDecided(request.getDecidedBy()), request.getDecidedAt());
    }

    /** An object id belonging to nobody reads as undecided rather than as a blank name. */
    private String whoDecided(final String decidedBy) {
        return decidedBy == null ? null : directory.find(decidedBy).map(EntraUser::name).orElse(null);
    }

    // A short code with no catalogue row names itself.
    private List<String> apiTitles(final long applicationId) {
        final List<ApplicationApiEntity> subscriptions =
            applicationApiRepository.findByApplicationIdOrderBySubscribedAtAsc(applicationId);
        final Map<String, String> titles = marketplaceApiRepository
            .findAllById(subscriptions.stream().map(ApplicationApiEntity::getShortCode).distinct().toList())
            .stream()
            .collect(Collectors.toMap(MarketplaceApiEntity::getShortCode, MarketplaceApiEntity::getTitle));
        return subscriptions.stream().map(api -> titles.getOrDefault(api.getShortCode(), api.getShortCode())).toList();
    }

    private AdminApplicationSummary.Owner ownerOf(final UserEntity user) {
        return user == null ? null : ownerOf(user, directory.find(user.getEntraObjectId()).orElse(null));
    }

    private static AdminApplicationSummary.Owner ownerOf(final UserEntity user, final Map<String, EntraUser> people) {
        return user == null ? null : ownerOf(user, people.get(user.getEntraObjectId()));
    }

    private static AdminApplicationSummary.Owner ownerOf(final UserEntity user, final EntraUser person) {
        return new AdminApplicationSummary.Owner(user.getId(), person == null ? null : person.name(),
            person == null ? null : person.email());
    }
}
