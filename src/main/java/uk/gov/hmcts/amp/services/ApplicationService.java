package uk.gov.hmcts.amp.services;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.config.EntraProperties;
import uk.gov.hmcts.amp.domain.ApiGrant;
import uk.gov.hmcts.amp.domain.ApiSubscriptionResponse;
import uk.gov.hmcts.amp.domain.AppRegistration;
import uk.gov.hmcts.amp.domain.ApplicationRequest;
import uk.gov.hmcts.amp.domain.ApplicationResponse;
import uk.gov.hmcts.amp.domain.SubscribedApiResponse;
import uk.gov.hmcts.amp.domain.SubscriptionKey;
import uk.gov.hmcts.amp.entity.ApplicationApiEntity;
import uk.gov.hmcts.amp.entity.ApplicationEntity;
import uk.gov.hmcts.amp.entity.MarketplaceApiEntity;
import uk.gov.hmcts.amp.entity.UserEntity;
import uk.gov.hmcts.amp.repository.ApplicationApiRepository;
import uk.gov.hmcts.amp.repository.ApplicationRepository;
import uk.gov.hmcts.amp.repository.MarketplaceApiRepository;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** Every call resolves the caller first, so no user can reach another's applications. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplicationService {

    private static final int HINT_LENGTH = 3;

    private final ApplicationRepository applications;
    private final UserService users;
    private final EntraAppRegistrationService registrations;
    private final ApplicationApiRepository applicationApis;
    private final MarketplaceApiRepository apis;
    private final ApimSubscriptionKeyService subscriptionKeys;
    private final ClockService clockService;
    private final EntraProperties entra;

    public List<ApplicationResponse> list(final String callerObjectId) {
        final UserEntity user = users.requireSignedIn(callerObjectId);
        final Map<String, String> titles = titles();
        return applications.findByUserIdOrderByCreatedAtAsc(user.getId()).stream()
            .map(application -> response(application, titles))
            .toList();
    }

    public ApplicationResponse get(final String callerObjectId, final String clientId) {
        return response(requireOwned(users.requireSignedIn(callerObjectId), clientId));
    }

    // Undo the registration if the row fails: an application nobody owns can't be found or deleted.
    public ApplicationResponse create(final String callerObjectId, final ApplicationRequest request) {
        final UserEntity user = users.requireSignedIn(callerObjectId);
        final String appname = request.appname();
        if (applications.existsByUserIdAndAppname(user.getId(), appname)) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "You already have an application called " + request.name() + "."
            );
        }

        final AppRegistration registered =
            registrations.register(UserService.namePrefix(user) + appname, grantsFor(request.apis()));
        try {
            return response(save(user, request, appname, registered))
                .withSecret(registered.clientSecret());
        } catch (final RuntimeException couldNotSave) {
            removeOrphan(registered, couldNotSave);
            throw couldNotSave;
        }
    }

    public ApiSubscriptionResponse subscribe(final String callerObjectId, final String clientId,
                                             final String shortCode) {
        final UserEntity user = users.requireSignedIn(callerObjectId);
        final ApplicationEntity application = requireOwned(user, clientId);
        final MarketplaceApiEntity api = requireKnownApi(shortCode);
        requireNotAlreadySubscribed(application, api);

        final String name = UserService.namePrefix(user) + application.getAppname()
            + "-" + api.getShortCode();
        // The name is fixed per user, application and API: one already there was left by a failed attempt.
        final Optional<SubscriptionKey> unrecorded = subscriptionKeys.find(callerObjectId, name)
            .filter(existing -> api.getProductId().equals(existing.productId()));
        unrecorded.ifPresent(existing -> log.warn("Recording APIM subscription {}, which had no row", name));
        final SubscriptionKey subscription = unrecorded
            .orElseGet(() -> subscriptionKeys.create(callerObjectId, name, api.getProductId()));

        try {
            record(application, api, name, subscription.primaryKey());
        } catch (final RuntimeException couldNotRecord) {
            if (applicationApis.findBySubscriptionName(name).isPresent()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                    application.getName() + " is already subscribed to " + api.getShortCode() + ".");
            }
            if (unrecorded.isEmpty()) {
                removeUnrecorded(callerObjectId, name, couldNotRecord);
            }
            throw couldNotRecord;
        }
        log.info("Subscribed application {} to {} as {}", clientId, api.getShortCode(), name);
        return new ApiSubscriptionResponse(
            api.getShortCode(), api.getTitle(), api.getProductId(),
            name, subscription.primaryKey()
        );
    }

    private void removeUnrecorded(final String callerObjectId, final String name, final RuntimeException cause) {
        try {
            subscriptionKeys.delete(callerObjectId, name);
            log.warn("Could not record APIM subscription {}; removed it", name);
        } catch (final RuntimeException cleanupFailed) {
            cause.addSuppressed(cleanupFailed);
            log.error("Could not record APIM subscription {} and could not remove it either", name, cleanupFailed);
        }
    }

    // Taken from configuration, never the caller, as the resource app id is the token audience.
    private ApiGrant grantFor(final String shortCode) {
        final MarketplaceApiEntity api = requireKnownApi(shortCode);
        return new ApiGrant(api.getShortCode(), entra.resourceAppId(api.getShortCode()), api.getRole());
    }

    private List<ApiGrant> grantsFor(final List<String> shortCodes) {
        return shortCodes.stream().map(this::grantFor).toList();
    }

    public void forgetApi(final String subscriptionName) {
        applicationApis.findBySubscriptionName(subscriptionName)
            .ifPresent(applicationApis::delete);
    }

    public void grantAccess(final String callerObjectId, final String clientId,
                            final String shortCode) {
        final ApplicationEntity application = requireOwned(users.requireSignedIn(callerObjectId), clientId);
        final ApiGrant grant = grantFor(shortCode);
        registrations.grantApiAccess(clientId, grant.resourceAppId(), grant.role());
        recordRole(application, grant.shortCode(), true);
    }

    public void revokeAccess(final String callerObjectId, final String clientId,
                             final String shortCode) {
        final ApplicationEntity application = requireOwned(users.requireSignedIn(callerObjectId), clientId);
        final ApiGrant grant = grantFor(shortCode);
        registrations.revokeApiAccess(clientId, grant.resourceAppId(), grant.role());
        recordRole(application, grant.shortCode(), false);
    }

    // Entra already holds the change, so a failed row write is logged, not returned; granting again is harmless.
    private void recordRole(final ApplicationEntity application, final String shortCode,
                                 final boolean granted) {
        try {
            applicationApis.findByApplicationIdAndShortCode(application.getId(), shortCode).ifPresent(row -> {
                row.setRoleGrantedAt(granted ? LocalDateTime.ofInstant(clockService.now(), ZoneOffset.UTC) : null);
                applicationApis.save(row);
            });
        } catch (final RuntimeException couldNotRecord) {
            log.warn("Could not record the {} role for application {}", shortCode, application.getClientId(),
                couldNotRecord);
        }
    }

    // A failed row write still returns the new secret; the stale hint is corrected on the next read.
    public ApplicationResponse regenerateSecret(final String callerObjectId, final String clientId) {
        final ApplicationEntity application = requireOwned(users.requireSignedIn(callerObjectId), clientId);
        final AppRegistration regenerated =
            registrations.regenerateSecret(clientId, application.getSecretKeyId());
        final LocalDateTime now = clockService.nowOffsetUTC().toLocalDateTime();

        application.setSecretHint(hint(regenerated.clientSecret()));
        application.setSecretKeyId(regenerated.keyId());
        application.setSecretExpiresAt(expiry(regenerated, now));
        final ApplicationEntity saved = applications.saveAndFlush(application);
        log.info("Regenerated the secret for application {} of userId {}", clientId, saved.getUser().getId());
        return response(saved).withSecret(regenerated.clientSecret());
    }

    public void delete(final String callerObjectId, final String clientId) {
        final ApplicationEntity application = requireOwned(users.requireSignedIn(callerObjectId), clientId);
        revokeKeys(callerObjectId, application);
        forgetInEntra(clientId);
        applications.delete(application);
        log.info("Deleted application {} for userId {}", clientId, application.getUser().getId());
    }

    // Revoke the keys too: they outlive the application and would keep opening the gateway.
    private void revokeKeys(final String callerObjectId, final ApplicationEntity application) {
        applicationApis.findByApplicationId(application.getId()).forEach(subscribed -> {
            try {
                subscriptionKeys.delete(callerObjectId, subscribed.getSubscriptionName());
            } catch (final ResponseStatusException refused) {
                if (refused.getStatusCode() != HttpStatus.NOT_FOUND) {
                    throw refused;
                }
                log.warn("API Management has no subscription {}", subscribed.getSubscriptionName());
            }
        });
    }

    // Already gone from Entra is the state we want, not a failure.
    private void forgetInEntra(final String clientId) {
        try {
            registrations.delete(clientId);
        } catch (final ResponseStatusException refused) {
            if (refused.getStatusCode() != HttpStatus.NOT_FOUND) {
                throw refused;
            }
            log.warn("Entra has no registration for {}; removing the row it left behind", clientId);
        }
    }

    private ApplicationEntity save(final UserEntity user, final ApplicationRequest request, final String appname,
                                   final AppRegistration registered) {
        final LocalDateTime now = LocalDateTime.ofInstant(clockService.now(), ZoneOffset.UTC);
        final ApplicationEntity application = new ApplicationEntity();
        application.setUser(user);
        application.setName(request.name().trim());
        application.setAppname(appname);
        application.setClientId(registered.clientId());
        application.setObjectId(registered.objectId());
        application.setSecretHint(hint(registered.clientSecret()));
        application.setSecretKeyId(registered.keyId());
        application.setSecretExpiresAt(expiry(registered, now));
        application.setCreatedAt(now);
        final ApplicationEntity saved = applications.saveAndFlush(application);
        log.info("Registered application {} for userId {}", saved.getClientId(), user.getId());
        return saved;
    }

    private void removeOrphan(final AppRegistration registered, final RuntimeException cause) {
        try {
            registrations.deleteRegistered(registered);
            log.warn("Could not record application {}; removed it from Entra", registered.clientId());
        } catch (final RuntimeException cleanupFailed) {
            cause.addSuppressed(cleanupFailed);
            log.error(
                "Could not record application {} and could not remove it either",
                registered.clientId(), cleanupFailed
            );
        }
    }

    private ApplicationResponse response(final ApplicationEntity application) {
        return response(application, titles());
    }

    // Access counts as granted once every subscribed API has its role.
    private ApplicationResponse response(final ApplicationEntity application, final Map<String, String> titles) {
        final List<ApplicationApiEntity> subscribed =
            applicationApis.findByApplicationIdOrderBySubscribedAtAsc(application.getId());
        final List<SubscribedApiResponse> listed = subscribed.stream()
            .map(row -> SubscribedApiResponse.from(row, titles.getOrDefault(row.getShortCode(), row.getShortCode())))
            .toList();
        final boolean accessGranted = subscribed.stream().allMatch(row -> row.getRoleGrantedAt() != null);
        return ApplicationResponse.from(entra.tenantId(), application, listed, accessGranted);
    }

    private Map<String, String> titles() {
        return apis.findAll().stream()
            .collect(Collectors.toMap(MarketplaceApiEntity::getShortCode, MarketplaceApiEntity::getTitle));
    }

    // 404 not 403, so the response doesn't confirm someone else's application exists.
    private ApplicationEntity requireOwned(final UserEntity user, final String clientId) {
        return applications.findByClientId(clientId)
            .filter(application -> application.getUser().getId().equals(user.getId()))
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "No application with client id " + clientId + "."
            ));
    }

    private void record(final ApplicationEntity application, final MarketplaceApiEntity api,
                        final String subscriptionName, final String key) {
        final ApplicationApiEntity row = new ApplicationApiEntity();
        row.setApplication(application);
        row.setShortCode(api.getShortCode());
        row.setProductId(api.getProductId());
        row.setSubscriptionName(subscriptionName);
        row.setKeyHint(hint(key));
        row.setSubscribedAt(LocalDateTime.ofInstant(clockService.now(), ZoneOffset.UTC));
        applicationApis.saveAndFlush(row);
    }

    private MarketplaceApiEntity requireKnownApi(final String shortCode) {
        return apis.findById(shortCode)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "No API with short code " + shortCode + "."
            ));
    }

    private void requireNotAlreadySubscribed(final ApplicationEntity application,
                                             final MarketplaceApiEntity api) {
        if (applicationApis.existsByApplicationIdAndShortCode(application.getId(), api.getShortCode())) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                application.getName() + " is already subscribed to " + api.getShortCode() + "."
            );
        }
    }

    private static String hint(final String secret) {
        return secret == null || secret.length() < HINT_LENGTH ? "" : secret.substring(0, HINT_LENGTH);
    }

    private static LocalDateTime expiry(final AppRegistration registered, final LocalDateTime fallback) {
        return registered.secretExpiresAt() == null
            ? fallback.plusYears(2)
            : registered.secretExpiresAt().atZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }
}
