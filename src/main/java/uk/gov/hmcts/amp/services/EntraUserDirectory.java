package uk.gov.hmcts.amp.services;

import com.microsoft.graph.directoryobjects.getbyids.GetByIdsPostRequestBody;
import com.microsoft.graph.directoryobjects.getbyids.GetByIdsPostResponse;
import com.microsoft.graph.models.User;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.kiota.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import uk.gov.hmcts.amp.domain.EntraUser;
import uk.gov.hmcts.amp.metrics.DependencyMetrics;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static uk.gov.hmcts.amp.metrics.DependencyMetrics.GRAPH;

/**
 * Names and email addresses are read from Entra rather than stored. A user Entra does not have comes
 * back as an unknown user with no email address; a lookup that fails comes back empty.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EntraUserDirectory {

    private static final int NOT_FOUND = 404;
    private static final int MAX_IDS_PER_CALL = 1000;
    private static final String[] FIELDS = {"id", "displayName", "mail", "userPrincipalName"};

    private final GraphServiceClient graph;
    private final DependencyMetrics metrics;

    public Optional<EntraUser> find(final String objectId) {
        if (objectId == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(metrics.time(GRAPH, "get_user", () ->
                graph.users().byUserId(objectId).get(request -> request.queryParameters.select = FIELDS)))
                .map(EntraUserDirectory::toEntraUser);
        } catch (final ApiException e) {
            if (e.getResponseStatusCode() == NOT_FOUND) {
                return Optional.of(EntraUser.unknown(objectId));
            }
            log.warn("Entra user {} could not be read: {}", objectId, e.getMessage());
            return Optional.empty();
        } catch (final RuntimeException e) {
            log.warn("Entra user {} could not be read: {}", objectId, e.getMessage());
            return Optional.empty();
        }
    }

    /** Keyed on the lower case object id. */
    public Map<String, EntraUser> findAll(final Collection<String> objectIds) {
        final List<String> wanted = objectIds.stream().filter(Objects::nonNull).distinct().toList();
        final Map<String, EntraUser> found = new HashMap<>();
        for (int from = 0; from < wanted.size(); from += MAX_IDS_PER_CALL) {
            final List<String> batch = wanted.subList(from, Math.min(from + MAX_IDS_PER_CALL, wanted.size()));
            try {
                final List<EntraUser> known = lookUp(batch);
                batch.forEach(objectId -> found.put(objectId, EntraUser.unknown(objectId)));
                known.forEach(user -> found.put(user.objectId(), user));
            } catch (final RuntimeException e) {
                log.warn("{} Entra users could not be read: {}", batch.size(), e.getMessage());
            }
        }
        return found;
    }

    /** Entra already holds whatever the token said, so there is nothing to keep. */
    public void signedIn(final EntraUser person) {
    }

    private List<EntraUser> lookUp(final List<String> objectIds) {
        final GetByIdsPostRequestBody body = new GetByIdsPostRequestBody();
        body.setIds(objectIds);
        body.setTypes(List.of("user"));
        final GetByIdsPostResponse response =
            metrics.time(GRAPH, "get_users", () -> graph.directoryObjects().getByIds().post(body));
        if (response == null || response.getValue() == null) {
            throw new IllegalStateException("Entra gave no answer");
        }
        return response.getValue().stream()
            .filter(User.class::isInstance)
            .map(User.class::cast)
            .map(EntraUserDirectory::toEntraUser)
            .toList();
    }

    private static EntraUser toEntraUser(final User user) {
        return new EntraUser(user.getId().toLowerCase(Locale.UK), user.getDisplayName(),
            user.getMail() != null ? user.getMail() : user.getUserPrincipalName());
    }
}
