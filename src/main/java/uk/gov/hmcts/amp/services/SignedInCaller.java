package uk.gov.hmcts.amp.services;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.domain.SessionRequest;

import java.util.List;

@Component
public class SignedInCaller {

    public String objectId() {
        final String objectId = objectIdOrNull();
        if (objectId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in again.");
        }
        return objectId;
    }

    public SessionRequest profile() {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in again.");
        }
        final String email = token.getToken().getClaimAsString("email");
        final List<String> emails = token.getToken().getClaimAsStringList("emails");
        return new SessionRequest(
            token.getToken().getClaimAsString("oid"),
            email != null ? email : firstOf(emails),
            token.getToken().getClaimAsString("name"));
    }

    public String objectIdOrNull() {
        final Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken token) {
            return token.getToken().getClaimAsString("oid");
        }
        if (authentication == null || authentication instanceof AnonymousAuthenticationToken) {
            return null;
        }
        return authentication.getName();
    }

    private static String firstOf(final List<String> values) {
        return values == null || values.isEmpty() ? null : values.get(0);
    }
}
