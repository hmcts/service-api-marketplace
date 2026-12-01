package uk.gov.hmcts.amp.controllers;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RestController;
import uk.gov.hmcts.amp.audit.AuditAction;
import uk.gov.hmcts.amp.audit.LogAudit;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.domain.ApiAccess;
import uk.gov.hmcts.amp.domain.ApplicationRequest;
import uk.gov.hmcts.amp.mappers.ResponseMapper;
import uk.gov.hmcts.amp.services.SignedInCaller;
import uk.gov.hmcts.amp.openapi.api.ApplicationsApi;
import uk.gov.hmcts.amp.openapi.model.ApiKey;
import uk.gov.hmcts.amp.openapi.model.Application;
import uk.gov.hmcts.amp.openapi.model.CreatedApplication;
import uk.gov.hmcts.amp.openapi.model.RegeneratedSecret;
import uk.gov.hmcts.amp.services.ApplicationService;

import java.util.List;

@Slf4j
@RestController
@RequiredArgsConstructor
public class ApplicationController implements ApplicationsApi {

    private final ApplicationService applications;
    private final ResponseMapper mapper;
    private final SignedInCaller caller;

    @Override
    public List<Application> listApplications() {
        log.info("List applications");
        return mapper.toApplications(applications.list(caller.objectId()));
    }

    @Override
    public Application getApplication(final String clientId) {
        log.info("Read application {}", clientId);
        return mapper.toApplication(applications.get(caller.objectId(), clientId));
    }

    @Override
    @LogAudit(action = AuditAction.CONSUMER_APPLICATION_CREATED, target = "#result?.clientId")
    public CreatedApplication createApplication(final ApplicationRequest request) {
        log.info("Register application '{}'", request.name());
        return mapper.toCreatedApplication(applications.create(caller.objectId(), request));
    }

    @Override
    @LogAudit(action = AuditAction.CONSUMER_APPLICATION_ROLES_GRANTED, target = "#clientId",
        api = "#request.shortCode()")
    public void grantRole(final String clientId, final ApiAccess request) {
        log.info("Grant access to {} for application {}", request.shortCode(), clientId);
        applications.grantAccess(caller.objectId(), clientId, request.shortCode());
    }

    @Override
    @LogAudit(action = AuditAction.CONSUMER_APPLICATION_ROLES_REVOKED, target = "#clientId", api = "#api")
    public void revokeRole(final String clientId, final String api) {
        log.info("Revoke access to {} for application {}", api, clientId);
        applications.revokeAccess(caller.objectId(), clientId, api);
    }

    @Override
    @LogAudit(action = AuditAction.CONSUMER_APPLICATION_SECRET_REGENERATED, target = "#clientId")
    public RegeneratedSecret regenerateSecret(final String clientId) {
        log.info("Regenerate the client secret for application {}", clientId);
        return mapper.toRegeneratedSecret(applications.regenerateSecret(caller.objectId(), clientId));
    }

    @Override
    public ApiKey getSubscriptionKey(final String clientId, final String api) {
        throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, "Not built yet.");
    }

    @Override
    @LogAudit(action = AuditAction.CONSUMER_APPLICATION_DELETED, target = "#clientId")
    public void deleteApplication(final String clientId) {
        log.info("Delete application {}", clientId);
        applications.delete(caller.objectId(), clientId);
    }
}
