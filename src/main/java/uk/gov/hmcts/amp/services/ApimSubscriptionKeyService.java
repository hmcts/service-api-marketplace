package uk.gov.hmcts.amp.services;

import com.azure.core.management.exception.ManagementException;
import com.azure.resourcemanager.apimanagement.ApiManagementManager;
import com.azure.resourcemanager.apimanagement.models.SubscriptionContract;
import com.azure.resourcemanager.apimanagement.models.SubscriptionCreateParameters;
import com.azure.resourcemanager.apimanagement.models.SubscriptionKeysContract;
import com.azure.resourcemanager.apimanagement.models.SubscriptionState;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.metrics.DependencyMetrics;
import uk.gov.hmcts.amp.config.ApimProperties;
import uk.gov.hmcts.amp.domain.SubscriptionKey;

import java.util.List;
import java.util.Optional;

import static uk.gov.hmcts.amp.metrics.DependencyMetrics.APIM;

@Slf4j
@Service
@RequiredArgsConstructor
public class ApimSubscriptionKeyService {

    private static final String MATCH_ANY_STATE = "*";
    private static final String PRODUCTS = "/products/";

    private final ApiManagementManager apim;
    private final UserService users;
    private final ApimProperties apimProperties;
    private final DependencyMetrics metrics;



    public List<SubscriptionKey> list(final String callerObjectId) {
        final String prefix = prefixFor(callerObjectId);
        // The listing is paged lazily, so Azure is only called, and can only fail, inside the stream
        try {
            return metrics.time(APIM, "list_subscriptions", () -> apim.subscriptions()
                .list(apimProperties.resourceGroup(), apimProperties.serviceName()).stream()
                .map(ApimSubscriptionKeyService::asSubscriptionKey)
                .filter(subscription -> subscription.name().startsWith(prefix))
                .toList());
        } catch (final ManagementException e) {
            throw translate(prefix + "*", e);
        }
    }

    public SubscriptionKey create(final String callerObjectId, final String name, final String productId) {
        final String prefix = prefixFor(callerObjectId);
        if (!name.startsWith(prefix)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "A subscription name must start with " + prefix + ".");
        }
        // Azure's createOrUpdate is a PUT, so without this a second create silently re-points an
        // existing key at a different product and reports it as created.
        if (exists(name)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "A subscription named " + name + " already exists.");
        }
        final SubscriptionContract created;
        try {
            created = metrics.time(APIM, "create_subscription", () -> apim.subscriptions().createOrUpdate(
                apimProperties.resourceGroup(), apimProperties.serviceName(), name,
                new SubscriptionCreateParameters()
                    .withScope(PRODUCTS + productId)
                    .withDisplayName(name)
                    .withState(SubscriptionState.ACTIVE)));
            log.info("Created APIM subscription {}", name);
        } catch (final ManagementException e) {
            throw translate(name, e);
        }
        try {
            return withKeys(asSubscriptionKey(created));
        } catch (final ManagementException couldNotRead) {
            final RuntimeException failure = translate(name, couldNotRead);
            removeUnreturned(name, failure);
            throw failure;
        }
    }

    public Optional<SubscriptionKey> find(final String callerObjectId, final String name) {
        requireOwned(callerObjectId, name);
        try {
            final SubscriptionContract found = subscription(name);
            return Optional.of(withKeys(asSubscriptionKey(found)));
        } catch (final ManagementException e) {
            if (e.getResponse() != null && e.getResponse().getStatusCode() == HttpStatus.NOT_FOUND.value()) {
                return Optional.empty();
            }
            throw translate(name, e);
        }
    }

    public SubscriptionKey keyValues(final String callerObjectId, final String name) {
        requireOwned(callerObjectId, name);
        try {
            SubscriptionKeysContract secrets = secretsOf(name);
            return SubscriptionKey.keysOnly(name, secrets.primaryKey(), secrets.secondaryKey());
        } catch (final ManagementException e) {
            throw translate(name, e);
        }
    }

    public void delete(final String callerObjectId, final String name) {
        requireOwned(callerObjectId, name);
        // Azure answers a delete of something absent with success, which on a shared instance
        // leaves you unable to tell a revoked key from one that was never there.
        if (!exists(name)) {
            throw noSuchSubscription(name);
        }
        try {
            deleteSubscription(name);
            log.info("Deleted APIM subscription {}", name);
        } catch (final ManagementException e) {
            throw translate(name, e);
        }
    }

    // A key the caller never received is one nobody can revoke from here, so it does not stay live.
    private void removeUnreturned(final String name, final RuntimeException cause) {
        try {
            deleteSubscription(name);
            log.warn("Could not read the keys of APIM subscription {}; removed it", name);
        } catch (final RuntimeException cleanupFailed) {
            cause.addSuppressed(cleanupFailed);
            log.error("Could not read the keys of APIM subscription {} and could not remove it either",
                name, cleanupFailed);
        }
    }

    private String prefixFor(final String callerObjectId) {
        return UserService.namePrefix(users.requireSignedIn(callerObjectId));
    }

    /** 404 rather than 403, so a name outside the caller's own reads the same as one that does not exist. */
    private void requireOwned(final String callerObjectId, final String name) {
        if (!name.startsWith(prefixFor(callerObjectId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No subscription named " + name + ".");
        }
    }

    private boolean exists(final String name) {
        try {
            subscription(name);
            return true;
        } catch (final ManagementException e) {
            if (e.getResponse() != null && e.getResponse().getStatusCode() == HttpStatus.NOT_FOUND.value()) {
                return false;
            }
            throw translate(name, e);
        }
    }

    private SubscriptionKey withKeys(final SubscriptionKey subscription) {
        SubscriptionKeysContract secrets = secretsOf(subscription.name());
        return subscription.withKeys(secrets.primaryKey(), secrets.secondaryKey());
    }

    private SubscriptionContract subscription(final String name) {
        return metrics.time(APIM, "get_subscription", () -> apim.subscriptions()
            .get(apimProperties.resourceGroup(), apimProperties.serviceName(), name));
    }

    private SubscriptionKeysContract secretsOf(final String name) {
        return metrics.time(APIM, "get_keys", () -> apim.subscriptions()
            .listSecrets(apimProperties.resourceGroup(), apimProperties.serviceName(), name));
    }

    private void deleteSubscription(final String name) {
        metrics.run(APIM, "delete_subscription", () -> apim.subscriptions()
            .delete(apimProperties.resourceGroup(), apimProperties.serviceName(), name, MATCH_ANY_STATE));
    }

    private static SubscriptionKey asSubscriptionKey(final SubscriptionContract subscription) {
        return new SubscriptionKey(
            subscription.name(),
            subscription.displayName(),
            subscription.scope(),
            productIdIn(subscription.scope()),
            subscription.state() == null ? null : subscription.state().toString(),
            null, null);
    }

    // Azure returns the scope as a full resource path. Null for a subscription scoped to the whole
    // service or to all APIs rather than to one product.
    private static String productIdIn(final String scope) {
        if (scope == null) {
            return null;
        }
        int marker = scope.lastIndexOf(PRODUCTS);
        return marker < 0 ? null : scope.substring(marker + PRODUCTS.length());
    }

    // Azure's message names the resource group and instance, which the caller has no business seeing.
    /** A missing instance answers 404 too, so the message has to say where it looked. */
    private ResponseStatusException noSuchSubscription(final String name) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No subscription named " + name
            + " on " + apimProperties.serviceName() + " in " + apimProperties.resourceGroup());
    }

    private RuntimeException translate(final String name, final ManagementException cause) {
        if (cause.getResponse() != null && cause.getResponse().getStatusCode() == HttpStatus.NOT_FOUND.value()) {
            return noSuchSubscription(name);
        }
        if (cause.getResponse() != null && cause.getResponse().getStatusCode() == HttpStatus.FORBIDDEN.value()) {
            // API Management answered, and said no. Nothing the caller can do and nothing to retry:
            // the service identity has no role on the instance.
            log.error("API Management refused the service identity. It needs a role on the instance.", cause);
            return new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                "Not permitted to manage subscriptions on API Management.");
        }
        if (cause.getResponse() != null && HttpStatus.valueOf(cause.getResponse().getStatusCode()).is4xxClientError()) {
            log.error("API Management rejected the request for subscription {} with {}.",
                name, cause.getResponse().getStatusCode(), cause);
            return new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                "API Management rejected the request.");
        }
        log.error("APIM call for subscription {} failed.", name, cause);
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY,
            "Could not reach API Management. Please try again.");
    }
}
