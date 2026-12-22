package uk.gov.hmcts.amp.controllers;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.domain.EntraUser;
import uk.gov.hmcts.amp.domain.NotifyTestRequest;
import uk.gov.hmcts.amp.entity.UserEntity;
import uk.gov.hmcts.amp.notify.templates.ProductionRequestConsumerEmail;
import uk.gov.hmcts.amp.services.EntraUserDirectory;
import uk.gov.hmcts.amp.services.NotifyService;
import uk.gov.hmcts.amp.services.SignedInCaller;
import uk.gov.hmcts.amp.services.UserService;

import java.util.List;
import java.util.Map;

/**
 * Temporary, for checking the request email's wording. Sends only to the caller's own address in
 * Entra, never one in the body, so it can't be used to email strangers.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/notify-test")
public class NotifyTestController {

    private final NotifyService notify;
    private final UserService users;
    private final SignedInCaller signedIn;
    private final EntraUserDirectory directory;

    @PostMapping
    public Map<String, Object> sendToMyself(@RequestBody(required = false) final NotifyTestRequest request) {
        final UserEntity user = users.requireSignedIn(signedIn.objectId());
        final EntraUser caller = directory.find(user.getEntraObjectId())
            .filter(person -> person.email() != null)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Entra has no address for you."));
        final ProductionRequestConsumerEmail email = new ProductionRequestConsumerEmail(
            caller.email(),
            orElse(request == null ? null : request.consumerName(), orElse(caller.name(), "Marketplace User")),
            orElse(request == null ? null : request.applicationName(), "Case Viewer"),
            request == null || request.apis() == null || request.apis().isEmpty()
                ? List.of("Court Schedule", "Hearing Results") : request.apis(),
            orElse(request == null ? null : request.reference(), "AMP-TESTSEND"));

        log.info("Sending the production access request template to the caller, for template checking");
        notify.send(email);

        return Map.of("templateId", email.getTemplateId(),
            "consumerName", email.getConsumerName(),
            "applicationName", email.getApplicationName(),
            "apis", email.getApis(),
            "reference", email.getReference());
    }

    private static String orElse(final String given, final String fallback) {
        return given == null || given.isBlank() ? fallback : given;
    }
}
