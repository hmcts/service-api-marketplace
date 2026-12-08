package uk.gov.hmcts.amp.services;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.domain.AdminProductionRequestDetail;
import uk.gov.hmcts.amp.domain.Decision;
import uk.gov.hmcts.amp.domain.ProductionDecisionRequest;
import uk.gov.hmcts.amp.entity.ProductionRequestEntity;
import uk.gov.hmcts.amp.repository.ProductionRequestRepository;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

/**
 * Recording a decision issues nothing: client ids, secrets and subscription keys are still
 * created by hand afterwards. Nobody is told either, until the requester is emailed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductionDecisionService {

    private final ProductionRequestRepository requests;
    private final AdminService admin;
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
        requests.saveAndFlush(request);
        log.info("Production request {} decided {}", reference, decision.name());

        return admin.getProductionRequest(reference);
    }

    private static String trimmedOrNull(final String message) {
        if (message == null || message.isBlank()) {
            return null;
        }
        return message.trim();
    }
}
