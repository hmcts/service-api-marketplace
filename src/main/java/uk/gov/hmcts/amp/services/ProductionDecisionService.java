package uk.gov.hmcts.amp.services;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.config.NotifyProperties;
import uk.gov.hmcts.amp.domain.AdminProductionRequestDetail;
import uk.gov.hmcts.amp.domain.Decision;
import uk.gov.hmcts.amp.domain.ProductionDecisionRequest;
import uk.gov.hmcts.amp.entity.ProductionRequestEntity;
import uk.gov.hmcts.amp.entity.UserEntity;
import uk.gov.hmcts.amp.mappers.NotifyMapper;
import uk.gov.hmcts.amp.repository.ProductionRequestRepository;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

/**
 * Recording a decision issues nothing: client ids, secrets and subscription keys are still
 * created by hand afterwards.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductionDecisionService {

    private final ProductionRequestRepository requests;
    private final AdminService admin;
    private final NotifyService notify;
    private final NotifyProperties notifyProperties;
    private final NotifyMapper notifyMapper;
    private final ClockService clockService;

    public AdminProductionRequestDetail recordDecision(final String reference,
                                                       final ProductionDecisionRequest decisionRequest,
                                                       final String callerObjectId) {
        final Decision decision = Decision.fromStatus(decisionRequest.decision());
        final ProductionRequestEntity request = requests.findByReference(reference)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No request " + reference + "."));

        request.setStatus(decision.name());
        request.setDecisionMessage(trimmedOrNull(decisionRequest.message()));
        request.setDecidedBy(callerObjectId.trim().toLowerCase(Locale.UK));
        request.setDecidedAt(LocalDateTime.ofInstant(clockService.now(), ZoneOffset.UTC));
        final ProductionRequestEntity saved = requests.saveAndFlush(request);
        log.info("Production request {} decided {}", reference, decision.name());

        tellTheRequester(saved, decision);
        return admin.getProductionRequest(reference);
    }

    /**
     * Sent after the decision is written and its failure swallowed: the decision is recorded
     * either way, and failing the call would invite a retry that decides it twice. Sending
     * synchronously means a failed send is only logged; making one recoverable needs a queue.
     */
    private void tellTheRequester(final ProductionRequestEntity saved, final Decision decision) {
        final UserEntity requester = saved.getUser();
        if (requester == null) {
            log.info("Production request {} was decided; nobody is left to tell", saved.getReference());
            return;
        }
        try {
            notify.send(notifyMapper.toDecisionEmail(saved, requester, decision,
                notifyProperties.dataAccessTeam(), notifyProperties.marketplace()));
        } catch (final RuntimeException notSent) {
            log.error("Production request {} was decided but its email was not sent",
                saved.getReference(), notSent);
        }
    }

    private static String trimmedOrNull(final String message) {
        if (message == null || message.isBlank()) {
            return null;
        }
        return message.trim();
    }
}
