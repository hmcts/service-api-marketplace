package uk.gov.hmcts.amp.domain;

public record EntraUser(String objectId, String name, String email) {

    public static final String UNKNOWN_NAME = "Unknown user";

    public static EntraUser unknown(final String objectId) {
        return new EntraUser(objectId, UNKNOWN_NAME, null);
    }
}
