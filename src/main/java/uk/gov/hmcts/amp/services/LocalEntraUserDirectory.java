package uk.gov.hmcts.amp.services;

import com.microsoft.graph.serviceclient.GraphServiceClient;
import uk.gov.hmcts.amp.domain.EntraUser;
import uk.gov.hmcts.amp.metrics.DependencyMetrics;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Stands in for Entra when running locally with ENTRA_BYPASS=true. Knows each person as their last
 * sign-in token described them, and forgets them all on a restart.
 */
public class LocalEntraUserDirectory extends EntraUserDirectory {

    private final Map<String, EntraUser> people = new ConcurrentHashMap<>();

    public LocalEntraUserDirectory(final GraphServiceClient graph, final DependencyMetrics metrics) {
        super(graph, metrics);
    }

    @Override
    public Optional<EntraUser> find(final String objectId) {
        return Optional.ofNullable(objectId)
            .map(oid -> people.getOrDefault(oid, EntraUser.unknown(oid)));
    }

    @Override
    public Map<String, EntraUser> findAll(final Collection<String> objectIds) {
        return objectIds.stream().filter(Objects::nonNull).distinct()
            .collect(Collectors.toMap(oid -> oid, oid -> people.getOrDefault(oid, EntraUser.unknown(oid))));
    }

    @Override
    public void signedIn(final EntraUser person) {
        people.put(person.objectId(), person);
    }
}
