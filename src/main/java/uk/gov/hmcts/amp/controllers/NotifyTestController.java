package uk.gov.hmcts.amp.controllers;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uk.gov.hmcts.amp.domain.NotifyTestRequest;
import uk.gov.hmcts.amp.notify.templates.ProductionRequestConsumerEmail;
import uk.gov.hmcts.amp.entity.UserEntity;
import uk.gov.hmcts.amp.services.NotifyService;
import uk.gov.hmcts.amp.services.SignedInCaller;
import uk.gov.hmcts.amp.services.UserService;

import java.util.List;
import java.util.Map;

/**
 * Temporary, for checking the request email's wording. Sends only to the caller's own stored
 * address, never one in the body, so it can't be used to email strangers.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/notify-test")
public class NotifyTestController {

    private final NotifyService notify;
    private final UserService users;
    private final SignedInCaller signedIn;

    @PostMapping
    public Map<String, Object> sendToMyself(@RequestBody(required = false) final NotifyTestRequest request) {
        final UserEntity caller = users.requireSignedIn(signedIn.objectId());
        final ProductionRequestConsumerEmail email = new ProductionRequestConsumerEmail(
            caller.getEmail(),
            orElse(request == null ? null : request.consumerName(), displayName(caller)),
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

    private static String displayName(final UserEntity user) {
        final String name = (user.getFirstName() + " " + user.getLastName()).trim();
        return name.isEmpty() ? "Marketplace User" : name;
    }

    private static String orElse(final String given, final String fallback) {
        return given == null || given.isBlank() ? fallback : given;
    }
}
