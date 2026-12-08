package uk.gov.hmcts.amp.controllers;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.RestController;
import uk.gov.hmcts.amp.audit.AuditAction;
import uk.gov.hmcts.amp.audit.LogAudit;
import uk.gov.hmcts.amp.domain.ProductionDecisionRequest;
import uk.gov.hmcts.amp.mappers.ResponseMapper;
import uk.gov.hmcts.amp.openapi.api.AdminApi;
import uk.gov.hmcts.amp.openapi.model.AdminApplicationDetail;
import uk.gov.hmcts.amp.openapi.model.AdminApplicationSummary;
import uk.gov.hmcts.amp.openapi.model.AdminProductionRequestDetail;
import uk.gov.hmcts.amp.openapi.model.AdminProductionRequestSummary;
import uk.gov.hmcts.amp.openapi.model.AdminUser;
import uk.gov.hmcts.amp.openapi.model.AdminUserDetail;
import uk.gov.hmcts.amp.openapi.model.AuditEventPage;
import uk.gov.hmcts.amp.openapi.model.User;
import uk.gov.hmcts.amp.services.AdminService;
import uk.gov.hmcts.amp.services.AuditEventService;
import uk.gov.hmcts.amp.services.ProductionDecisionService;
import uk.gov.hmcts.amp.services.SignedInCaller;
import uk.gov.hmcts.amp.services.UserService;

import java.time.OffsetDateTime;
import java.util.List;

@Slf4j
@RestController
@RequiredArgsConstructor
public class AdminController implements AdminApi {

    private final AdminService admin;
    private final AuditEventService auditEvents;
    private final UserService users;
    private final ProductionDecisionService decisions;
    private final ResponseMapper mapper;
    private final SignedInCaller caller;

    @Override
    @LogAudit(action = AuditAction.ADMIN_USERS_LISTED)
    public List<AdminUser> listAdminUsers() {
        log.info("List users for an admin");
        return mapper.toAdminUsers(admin.listUsers());
    }

    @Override
    @LogAudit(action = AuditAction.ADMIN_USER_VIEWED, target = "#userId")
    public AdminUserDetail getAdminUser(final Long userId) {
        log.info("Read user {} for an admin", userId);
        return mapper.toAdminUserDetail(admin.getUser(userId));
    }

    @Override
    @LogAudit(action = AuditAction.ADMIN_USERS_LISTED)
    public List<User> listUsers() {
        log.info("List marketplace users");
        return mapper.toUsers(users.list());
    }

    @Override
    @LogAudit(action = AuditAction.ADMIN_USER_VIEWED, target = "#userId")
    public User getUser(final String userId) {
        log.info("Read marketplace user {}", userId);
        return mapper.toUser(users.get(userId));
    }

    @Override
    @LogAudit(action = AuditAction.ADMIN_APPLICATIONS_LISTED)
    public List<AdminApplicationSummary> listAdminApplications() {
        log.info("List applications for an admin");
        return mapper.toAdminApplicationSummaries(admin.listApplications());
    }

    @Override
    @LogAudit(action = AuditAction.ADMIN_APPLICATION_VIEWED, target = "#applicationId")
    public AdminApplicationDetail getAdminApplication(final Long applicationId) {
        log.info("Read application {} for an admin", applicationId);
        return mapper.toAdminApplicationDetail(admin.getApplication(applicationId));
    }

    @Override
    @LogAudit(action = AuditAction.ADMIN_PRODUCTION_REQUESTS_LISTED)
    public List<AdminProductionRequestSummary> listAdminProductionRequests() {
        log.info("List production credentials requests for an admin");
        return mapper.toAdminProductionRequestSummaries(admin.listProductionRequests());
    }

    @Override
    @LogAudit(action = AuditAction.ADMIN_PRODUCTION_REQUEST_VIEWED, target = "#reference")
    public AdminProductionRequestDetail getAdminProductionRequest(final String reference) {
        log.info("Read production credentials request {} for an admin", reference);
        return mapper.toAdminProductionRequestDetail(admin.getProductionRequest(reference));
    }

    @Override
    @LogAudit(action = AuditAction.ADMIN_PRODUCTION_REQUEST_DECIDED, target = "#reference")
    public AdminProductionRequestDetail recordProductionRequestDecision(
        final String reference, final ProductionDecisionRequest decision) {
        log.info("Record the {} decision on production credentials request {}",
            decision.decision(), reference);
        return mapper.toAdminProductionRequestDetail(
            decisions.recordDecision(reference, decision, caller.objectId()));
    }

    @Override
    public AuditEventPage searchAuditEvents(final String actor, final String target, final String action,
                                            final String outcome, final OffsetDateTime from,
                                            final OffsetDateTime to, final Integer page, final Integer size) {
        log.info("Search the audit trail for an admin");
        return mapper.toAuditEventPage(auditEvents.search(
            new AuditEventService.Search(actor, target, action, outcome, from, to, page, size)));
    }
}
