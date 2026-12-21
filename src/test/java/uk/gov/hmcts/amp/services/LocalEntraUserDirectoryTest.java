package uk.gov.hmcts.amp.services;

import org.junit.jupiter.api.Test;
import uk.gov.hmcts.amp.domain.EntraUser;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LocalEntraUserDirectoryTest {

    private static final String ADA = "aaaaaaaa-1111-2222-3333-444444444444";
    private static final String GRACE = "bbbbbbbb-1111-2222-3333-444444444444";

    private final LocalEntraUserDirectory directory = new LocalEntraUserDirectory(null, null);

    @Test
    void someone_who_signed_in_should_be_found_as_their_token_described_them() {
        directory.signedIn(new EntraUser(ADA, "Ada Lovelace", "ada@example.com"));

        assertThat(directory.find(ADA)).contains(new EntraUser(ADA, "Ada Lovelace", "ada@example.com"));
    }

    @Test
    void signing_in_again_should_replace_what_was_known() {
        directory.signedIn(new EntraUser(ADA, "Ada", "ada@example.com"));
        directory.signedIn(new EntraUser(ADA, "Ada Lovelace", "ada@example.com"));

        assertThat(directory.find(ADA)).map(EntraUser::name).contains("Ada Lovelace");
    }

    @Test
    void someone_who_never_signed_in_should_not_be_found() {
        assertThat(directory.find(GRACE)).isEmpty();
        assertThat(directory.find(null)).isEmpty();
    }

    @Test
    void finding_several_should_leave_out_whoever_never_signed_in() {
        directory.signedIn(new EntraUser(ADA, "Ada Lovelace", "ada@example.com"));

        assertThat(directory.findAll(Arrays.asList(ADA, GRACE, null, ADA))).containsOnlyKeys(ADA);
        assertThat(directory.findAll(List.of())).isEmpty();
    }
}
