package uk.gov.hmcts.amp.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import uk.gov.hmcts.amp.entity.ApplicationEntity;

import java.time.LocalDateTime;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApplicationResponse(Long id, String clientId, String tenantId, String name, String appname,
                                  String secretHint, LocalDateTime secretExpiresAt, LocalDateTime createdAt,
                                  List<SubscribedApiResponse> apis, Boolean accessGranted, String clientSecret) {

    /** The tenant is not stored per row: every application is registered in the one Entra tenant. */
    public static ApplicationResponse from(final String tenantId, final ApplicationEntity application,
                                           final List<SubscribedApiResponse> apis, final boolean accessGranted) {
        return new ApplicationResponse(application.getId(), application.getClientId(), tenantId,
            application.getName(), application.getAppname(), application.getSecretHint(),
            application.getSecretExpiresAt(), application.getCreatedAt(), apis, accessGranted, null);
    }

    public ApplicationResponse withSecret(final String secret) {
        return new ApplicationResponse(id, clientId, tenantId, name, appname, secretHint, secretExpiresAt,
            createdAt, apis, accessGranted, secret);
    }
}
