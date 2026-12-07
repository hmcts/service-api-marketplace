package uk.gov.hmcts.amp.services;

import com.microsoft.graph.applications.item.addpassword.AddPasswordPostRequestBody;
import com.microsoft.graph.applications.item.removepassword.RemovePasswordPostRequestBody;
import com.microsoft.graph.models.AppRole;
import com.microsoft.graph.models.AppRoleAssignment;
import com.microsoft.graph.models.AppRoleAssignmentCollectionResponse;
import com.microsoft.graph.models.Application;
import com.microsoft.graph.models.ApplicationCollectionResponse;
import com.microsoft.graph.models.PasswordCredential;
import com.microsoft.graph.models.ServicePrincipal;
import com.microsoft.graph.models.ServicePrincipalCollectionResponse;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.kiota.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.metrics.DependencyMetrics;
import uk.gov.hmcts.amp.config.EntraProperties;
import uk.gov.hmcts.amp.domain.ApiGrant;
import uk.gov.hmcts.amp.domain.AppRegistration;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import static java.util.Comparator.comparing;
import static java.util.Comparator.naturalOrder;
import static java.util.Comparator.nullsLast;
import static uk.gov.hmcts.amp.metrics.DependencyMetrics.GRAPH;

/**
 * Registers an Entra application and grants it app roles on each API's resource app, so the credentials it
 * hands back carry a roles claim that APIM's validate-jwt policy accepts.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EntraAppRegistrationService {

    private interface GraphCall<T> {
        T call();
    }

    /** What Graph answers when an assignment names a service principal that has not replicated yet. */
    private static final String NOT_YET_REPLICATED = "Not a valid reference update";

    private final GraphServiceClient graph;
    private final EntraProperties config;
    private final DependencyMetrics metrics;

    public List<AppRegistration> list() {
        requireCredential();
        List<AppRegistration> found = metrics.time(GRAPH, "list_applications", this::allApplications);
        found.sort(comparing(AppRegistration::created, nullsLast(naturalOrder())));
        return found;
    }

    private List<AppRegistration> allApplications() {
        List<AppRegistration> found = new ArrayList<>();
        ApplicationCollectionResponse page = graph.applications().get(request ->
            request.queryParameters.select = new String[] {"id", "appId", "displayName", "createdDateTime"});
        while (page != null) {
            page.getValue().forEach(application -> found.add(AppRegistration.summary(application.getId(),
                application.getAppId(), application.getDisplayName(), application.getCreatedDateTime())));
            String nextPage = page.getOdataNextLink();
            page = nextPage == null ? null : graph.applications().withUrl(nextPage).get();
        }
        return found;
    }

    public AppRegistration get(final String clientId) {
        requireCredential();
        return byClientId(clientId).withRoles(grantedRoles(clientId));
    }

    /**
     * Anything that fails once the application exists takes it away again, roles included: a registration
     * whose secret was shown but whose access was never granted is worse than none at all.
     */
    public AppRegistration register(final String applicationName, final List<ApiGrant> grants) {
        requireCredential();
        Application created = createApplication(applicationName);
        String objectId = created.getId();
        String clientId = created.getAppId();
        try {
            metrics.time(GRAPH, "create_service_principal",
                () -> withRetry("create service principal", () -> createServicePrincipal(clientId)));
            PasswordCredential secret = metrics.time(GRAPH, "add_password",
                () -> withRetry("add password", () -> addPassword(objectId)));
            grants.forEach(grant -> grantApiAccess(clientId, grant.resourceAppId(), grant.role()));

            List<String> apis = grants.stream().map(ApiGrant::shortCode).toList();
            log.info("Registered Entra application {} for '{}' with access to {}",
                clientId, applicationName, apis);
            return AppRegistration.registered(objectId, clientId, secret.getSecretText(),
                String.valueOf(secret.getKeyId()), apis, secret.getEndDateTime());
        } catch (final RuntimeException registrationFailed) {
            removeOrphan(objectId, registrationFailed);
            throw registrationFailed;
        }
    }

    public void delete(final String clientId) {
        requireCredential();
        deleteByObjectId(byClientId(clientId).objectId());
    }

    /**
     * The new secret is added before the old one is removed, so a failure at either step leaves the
     * old secret working: if the removal fails the new secret is taken away again.
     */
    public AppRegistration regenerateSecret(final String clientId, final String replacedKeyId) {
        requireCredential();
        AppRegistration existing = byClientId(clientId);
        String objectId = existing.objectId();
        PasswordCredential secret = withRetry("add password", () -> addPassword(objectId));
        String keyId = String.valueOf(secret.getKeyId());
        try {
            removePassword(objectId, replacedKeyId);
        } catch (final RuntimeException removalFailed) {
            discardUnusedSecret(objectId, keyId, removalFailed);
            throw removalFailed;
        }
        log.info("Regenerated the secret for Entra application {}", clientId);
        return AppRegistration.registered(objectId, clientId, secret.getSecretText(), keyId,
            existing.roles(), secret.getEndDateTime());
    }

    public void deleteRegistered(final AppRegistration registered) {
        requireCredential();
        deleteByObjectId(registered.objectId());
    }

    private void requireCredential() {
        if (!config.credentialConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "ENTRA_ONBOARDING_CLIENT_SECRET is not configured.");
        }
    }

    /** One filtered call, so finding an application costs the same however many the tenant holds. */
    private AppRegistration byClientId(final String clientId) {
        ApplicationCollectionResponse found = metrics.time(GRAPH, "find_application", () ->
            graph.applications().get(request -> {
                request.queryParameters.filter = "appId eq '" + clientId + "'";
                request.queryParameters.select = new String[] {"id", "appId", "displayName", "createdDateTime"};
            }));
        if (found == null || found.getValue() == null || found.getValue().isEmpty()) {
            throw noApplication(clientId);
        }
        Application application = found.getValue().getFirst();
        return AppRegistration.summary(application.getId(), application.getAppId(), application.getDisplayName(),
            application.getCreatedDateTime());
    }

    private static ResponseStatusException noApplication(final String clientId) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No application with client id " + clientId);
    }

    private Application createApplication(final String applicationName) {
        Application application = new Application();
        application.setDisplayName(applicationName);
        return metrics.time(GRAPH, "create_application", () -> graph.applications().post(application));
    }

    private ServicePrincipal createServicePrincipal(final String clientId) {
        ServicePrincipal servicePrincipal = new ServicePrincipal();
        servicePrincipal.setAppId(clientId);
        return graph.servicePrincipals().post(servicePrincipal);
    }

    private PasswordCredential addPassword(final String objectId) {
        PasswordCredential wanted = new PasswordCredential();
        wanted.setDisplayName("api-marketplace");
        AddPasswordPostRequestBody request = new AddPasswordPostRequestBody();
        request.setPasswordCredential(wanted);
        return graph.applications().byApplicationId(objectId).addPassword().post(request);
    }

    private void removeOrphan(final String objectId, final RuntimeException cause) {
        try {
            deleteByObjectId(objectId);
            log.warn("Registration failed after the application was created; removed orphaned {}", objectId);
        } catch (final RuntimeException cleanupFailed) {
            cause.addSuppressed(cleanupFailed);
            log.error("Registration failed and orphaned application {} could not be removed.",
                objectId, cleanupFailed);
        }
    }

    /**
     * The body is built per attempt. A Kiota model serialises its properties once and reports
     * itself unchanged afterwards, so resending one instance sends an empty body, and Graph
     * answers "The required parameter keyId not passed" to every attempt after the first.
     */
    private void removePassword(final String objectId, final String keyId) {
        final UUID key = UUID.fromString(keyId);
        withRetry("remove password", () -> {
            RemovePasswordPostRequestBody request = new RemovePasswordPostRequestBody();
            request.setKeyId(key);
            graph.applications().byApplicationId(objectId).removePassword().post(request);
            return null;
        });
    }

    private void discardUnusedSecret(final String objectId, final String keyId, final RuntimeException cause) {
        try {
            removePassword(objectId, keyId);
            log.warn("Could not remove the old secret for {}; took the new one away again", objectId);
        } catch (final RuntimeException cleanupFailed) {
            cause.addSuppressed(cleanupFailed);
            log.error("Application {} now holds two working secrets: neither the old one nor the "
                + "replacement could be removed", objectId, cleanupFailed);
        }
    }

    /** Takes the object id the caller already holds: a fresh application may not have reached the replica. */
    private void deleteByObjectId(final String objectId) {
        metrics.time(GRAPH, "delete_application", () -> withRetry("delete application", () -> {
            graph.applications().byApplicationId(objectId).delete();
            return null;
        }));
        log.info("Deleted Entra application {}", objectId);
    }

    /**
     * Assigns an app role on the API's service principal. Nothing in APIM changes: its
     * validate-jwt policy already requires the role, and the consumer's token starts carrying it.
     */
    public void grantApiAccess(final String consumerClientId, final String resourceAppId,
                               final String roleValue) {
        requireCredential();
        String consumerPrincipalId = servicePrincipalObjectId(consumerClientId,
            "No service principal for application " + consumerClientId);
        String apiPrincipalId = servicePrincipalObjectId(resourceAppId,
            "No service principal for the API " + resourceAppId);

        UUID roleId = appRoleId(apiPrincipalId, roleValue);
        try {
            metrics.run(GRAPH, "grant_role", () -> assignRole(consumerPrincipalId, apiPrincipalId, roleId));
        } catch (final ApiException e) {
            // Graph refuses a role the application already holds, which is the state the caller asked for.
            if (holds(consumerPrincipalId, apiPrincipalId, roleId)) {
                log.info("Application {} already holds {} on {}", consumerClientId, roleValue, resourceAppId);
                return;
            }
            throw assignmentRefused(e);
        }
        log.info("Granted {} on {} to application {}", roleValue, resourceAppId, consumerClientId);
    }

    /**
     * Graph is eventually consistent: the consumer's service principal can be found on one replica
     * and still be unknown to the one that takes the assignment, which answers "Not a valid reference
     * update." That clears within seconds, so only that answer is retried; any other refusal goes
     * straight back to the caller. The body is built per attempt, as a Kiota model serialises once.
     */
    private void assignRole(final String consumerPrincipalId, final String apiPrincipalId, final UUID roleId) {
        for (int attempt = 1; ; attempt++) {
            AppRoleAssignment assignment = new AppRoleAssignment();
            assignment.setPrincipalId(UUID.fromString(consumerPrincipalId));
            assignment.setResourceId(UUID.fromString(apiPrincipalId));
            assignment.setAppRoleId(roleId);
            try {
                graph.servicePrincipals().byServicePrincipalId(apiPrincipalId).appRoleAssignedTo().post(assignment);
                return;
            } catch (final ApiException e) {
                if (!notYetReplicated(e) || attempt >= config.maxAttempts()) {
                    throw e;
                }
                log.warn("Graph does not know service principal {} yet; assigning the role again ({}/{})",
                    consumerPrincipalId, attempt, config.maxAttempts());
                pause(config.retryDelayMillis());
            }
        }
    }

    private static boolean notYetReplicated(final ApiException refusal) {
        return refusal.getResponseStatusCode() == HttpStatus.BAD_REQUEST.value()
            && refusal.getMessage() != null && refusal.getMessage().contains(NOT_YET_REPLICATED);
    }

    /**
     * Takes back what grantApiAccess gave. An assignment that is already gone is the state the
     * caller asked for, so finding nothing to remove is not a failure.
     */
    public void revokeApiAccess(final String consumerClientId, final String resourceAppId,
                                final String roleValue) {
        requireCredential();
        String consumerPrincipalId = servicePrincipalObjectId(consumerClientId,
            "No service principal for application " + consumerClientId);
        String apiPrincipalId = servicePrincipalObjectId(resourceAppId,
            "No service principal for the API " + resourceAppId);
        UUID roleId = appRoleId(apiPrincipalId, roleValue);
        Optional<String> assignmentId = assignmentId(consumerPrincipalId, apiPrincipalId, roleId);

        if (assignmentId.isEmpty()) {
            log.info("Application {} does not hold {} on {}", consumerClientId, roleValue, resourceAppId);
            return;
        }
        try {
            metrics.run(GRAPH, "revoke_role", () -> graph.servicePrincipals().byServicePrincipalId(apiPrincipalId)
                .appRoleAssignedTo().byAppRoleAssignmentId(assignmentId.get()).delete());
        } catch (final ApiException e) {
            throw assignmentRefused(e);
        }
        log.info("Revoked {} on {} from application {}", roleValue, resourceAppId, consumerClientId);
    }

    /** Retried: run straight after registering, the service principal is seconds old and may not have replicated. */
    private String servicePrincipalObjectId(final String appId, final String notFound) {
        return metrics.time(GRAPH, "find_service_principal", () -> withRetry("find service principal " + appId, () -> {
            ServicePrincipalCollectionResponse found = graph.servicePrincipals().get(request ->
                request.queryParameters.filter = "appId eq '" + appId + "'");
            if (found == null || found.getValue() == null || found.getValue().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, notFound);
            }
            return found.getValue().getFirst().getId();
        }));
    }

    private UUID appRoleId(final String apiPrincipalId, final String roleValue) {
        List<AppRole> roles = appRolesOf(apiPrincipalId);
        return roles.stream()
            .filter(role -> roleValue.equals(role.getValue()))
            .map(AppRole::getId)
            .findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "The API offers no role '" + roleValue + "'. It has: "
                    + roles.stream().map(AppRole::getValue).toList()));
    }

    private List<String> grantedRoles(final String clientId) {
        String principalId = servicePrincipalObjectId(clientId, "No service principal for " + clientId);
        Map<String, Map<UUID, String>> rolesByResource = new HashMap<>();
        return assignmentsFor(principalId).stream()
            .map(assignment -> rolesByResource
                .computeIfAbsent(String.valueOf(assignment.getResourceId()), this::rolesOfferedBy)
                .get(assignment.getAppRoleId()))
            .filter(Objects::nonNull)
            .sorted()
            .toList();
    }

    private Optional<String> assignmentId(final String principalId, final String apiPrincipalId, final UUID roleId) {
        UUID apiPrincipal = UUID.fromString(apiPrincipalId);
        return assignmentsFor(principalId).stream()
            .filter(assignment -> roleId.equals(assignment.getAppRoleId())
                && apiPrincipal.equals(assignment.getResourceId()))
            .map(AppRoleAssignment::getId)
            .findFirst();
    }

    /** False when the assignments cannot be read, so the original refusal is what the caller sees. */
    private boolean holds(final String principalId, final String apiPrincipalId, final UUID roleId) {
        try {
            return assignmentId(principalId, apiPrincipalId, roleId).isPresent();
        } catch (final RuntimeException couldNotRead) {
            return false;
        }
    }

    private List<AppRoleAssignment> assignmentsFor(final String principalId) {
        AppRoleAssignmentCollectionResponse response = metrics.time(GRAPH, "list_role_assignments",
            () -> graph.servicePrincipals().byServicePrincipalId(principalId).appRoleAssignments().get());
        return response == null || response.getValue() == null ? List.of() : response.getValue();
    }

    /** Each API defines its own roles, so the names come from the resource the grant was made on. */
    private Map<UUID, String> rolesOfferedBy(final String resourcePrincipalId) {
        List<AppRole> offered = appRolesOf(resourcePrincipalId);
        return offered == null ? Map.of()
            : offered.stream().collect(Collectors.toMap(AppRole::getId, AppRole::getValue));
    }

    private List<AppRole> appRolesOf(final String servicePrincipalId) {
        return metrics.time(GRAPH, "get_api_roles",
            () -> graph.servicePrincipals().byServicePrincipalId(servicePrincipalId).get().getAppRoles());
    }

    /** 500 rather than 503: only a consent grant fixes this, and a 503 invites a client to retry forever. */
    private ResponseStatusException assignmentRefused(final ApiException cause) {
        log.error("Graph refused the app role assignment with {}: {}",
            cause.getResponseStatusCode(), cause.getMessage(), cause);
        if (cause.getResponseStatusCode() == HttpStatus.FORBIDDEN.value()) {
            return new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                "Graph refused the app role assignment. The onboarding identity needs the "
                    + "AppRoleAssignment.ReadWrite.All application permission.", cause);
        }
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not assign the app role.", cause);
    }

    private <T> T withRetry(final String description, final GraphCall<T> call) {
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= config.maxAttempts(); attempt++) {
            try {
                return call.call();
            } catch (final RuntimeException e) {
                lastFailure = e;
                log.warn("Graph call '{}' failed on attempt {}/{}: {}", description, attempt, config.maxAttempts(),
                    e.getMessage());
                if (attempt < config.maxAttempts()) {
                    pause(config.retryDelayMillis());
                }
            }
        }
        log.error("Graph call '{}' did not succeed after {} attempts.", description, config.maxAttempts(), lastFailure);
        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
            "Could not register the application. Please try again.", lastFailure);
    }

    private void pause(final int millis) {
        try {
            Thread.sleep(millis);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Interrupted while retrying.");
        }
    }
}
