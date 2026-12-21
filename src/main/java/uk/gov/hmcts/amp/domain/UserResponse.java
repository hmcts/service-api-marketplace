package uk.gov.hmcts.amp.domain;

import uk.gov.hmcts.amp.entity.UserEntity;

import java.time.LocalDateTime;

public record UserResponse(Long id, String userReference, String entraObjectId, String email, String name,
                           String status, LocalDateTime createdAt, LocalDateTime lastLoginAt) {

    public static UserResponse from(final UserEntity user, final EntraUser person) {
        return new UserResponse(user.getId(), String.format("user%03d", user.getId()), user.getEntraObjectId(),
            person == null ? null : person.email(), person == null ? null : person.name(), user.getStatus(),
            user.getCreatedAt(), user.getLastLoginAt());
    }
}
