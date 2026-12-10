package uk.gov.hmcts.amp.domain;

import java.util.Arrays;

/** Slug and label on one constant, so a new answer can't be added without its reviewer wording. */
public interface Answer {

    String slug();

    String label();

    // Stored values are validated on the way in, so an unknown slug means bad data, not a blank.
    static <E extends Enum<E> & Answer> E fromSlug(final E[] values, final String slug, final Class<E> type) {
        if (slug == null) {
            return null;
        }
        return Arrays.stream(values)
            .filter(value -> slug.equals(value.slug()))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException(
                "%s has no value for '%s'.".formatted(type.getSimpleName(), slug)));
    }
}
