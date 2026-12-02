package uk.gov.hmcts.amp.services;

import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.entity.AuditEventEntity;
import uk.gov.hmcts.amp.repository.AuditEventRepository;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class AuditEventService {

    static final Duration DEFAULT_WINDOW = Duration.ofDays(30);
    static final Duration MAX_WINDOW = Duration.ofDays(366);

    private static final Set<String> OUTCOMES = Set.of("SUCCESS", "FAILURE");

    private final AuditEventRepository auditEvents;
    private final ClockService clockService;

    public record Search(String actor, String target, String action, String outcome,
                         OffsetDateTime from, OffsetDateTime to, int page, int size) {
    }

    public Page<AuditEventEntity> search(final Search search) {
        final OffsetDateTime to = search.to() != null ? search.to() : clockService.nowOffsetUTC();
        final OffsetDateTime from = search.from() != null ? search.from() : to.minus(DEFAULT_WINDOW);
        if (!from.isBefore(to)) {
            throw badRequest("from must be before to.");
        }
        if (Duration.between(from, to).compareTo(MAX_WINDOW) > 0) {
            throw badRequest("The window from from to to can be at most 366 days.");
        }
        if (search.outcome() != null && !OUTCOMES.contains(search.outcome())) {
            throw badRequest("outcome must be SUCCESS or FAILURE.");
        }

        final Specification<AuditEventEntity> matching = (root, query, cb) -> {
            final List<Predicate> where = new ArrayList<>();
            where.add(cb.greaterThanOrEqualTo(root.get("occurredAt"), from));
            where.add(cb.lessThan(root.get("occurredAt"), to));
            if (search.actor() != null) {
                where.add(cb.equal(root.get("actorOid"), search.actor()));
            }
            if (search.target() != null) {
                where.add(cb.equal(root.get("target"), search.target()));
            }
            if (search.action() != null) {
                where.add(cb.equal(root.get("action"), search.action()));
            }
            if (search.outcome() != null) {
                where.add(cb.equal(root.get("outcome"), search.outcome()));
            }
            return cb.and(where.toArray(Predicate[]::new));
        };
        return auditEvents.findAll(matching, PageRequest.of(search.page(), search.size(),
            Sort.by(Sort.Order.desc("occurredAt"), Sort.Order.desc("id"))));
    }

    private static ResponseStatusException badRequest(final String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
