package uk.gov.hmcts.amp.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.domain.EntraUser;
import uk.gov.hmcts.amp.domain.SessionRequest;
import uk.gov.hmcts.amp.domain.UserResponse;
import uk.gov.hmcts.amp.entity.UserEntity;
import uk.gov.hmcts.amp.repository.UserRepository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    private static final String OID = "aaaaaaaa-1111-2222-3333-444444444444";
    private static final String OTHER_OID = "bbbbbbbb-1111-2222-3333-444444444444";
    private static final Instant NOW = Instant.parse("2026-10-15T09:00:00Z");
    private static final LocalDateTime NOW_UTC = LocalDateTime.of(2026, 10, 15, 9, 0);
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 1, 1, 12, 0);

    @Mock
    private UserRepository userRepository;
    @Mock
    private ClockService clockService;
    @Mock
    private EntraUserDirectory directory;

    @InjectMocks
    private UserService userService;

    @Test
    void listing_users_should_come_back_in_row_order() {
        when(userRepository.findAll(Sort.by("id"))).thenReturn(List.of(saved(1L, OID), saved(2L, OTHER_OID)));

        assertThat(userService.list()).extracting(UserResponse::userReference)
            .containsExactly("user001", "user002");
    }

    @Test
    void listing_users_should_take_names_and_emails_from_entra() {
        when(userRepository.findAll(Sort.by("id"))).thenReturn(List.of(saved(1L, OID), saved(2L, OTHER_OID)));
        when(directory.findAll(List.of(OID, OTHER_OID)))
            .thenReturn(Map.of(OID, new EntraUser(OID, "Joe Bloggs", "joe@example.com")));

        assertThat(userService.list())
            .extracting(UserResponse::name, UserResponse::email)
            .containsExactly(tuple("Joe Bloggs", "joe@example.com"),
                tuple(null, null));
    }

    @Test
    void getting_a_user_should_take_the_name_and_email_from_entra() {
        when(userRepository.findById(2L)).thenReturn(Optional.of(saved(2L, OTHER_OID)));
        when(directory.find(OTHER_OID))
            .thenReturn(Optional.of(new EntraUser(OTHER_OID, "Ada Lovelace", "ada@example.com")));

        UserResponse result = userService.get("2");

        assertThat(result.name()).isEqualTo("Ada Lovelace");
        assertThat(result.email()).isEqualTo("ada@example.com");
    }

    @Test
    void numeric_user_id_should_be_read_as_the_row_id() {
        when(userRepository.findById(2L)).thenReturn(Optional.of(saved(2L, OTHER_OID)));

        assertThat(userService.get("2").userReference()).isEqualTo("user002");
    }

    @Test
    void anything_else_should_be_read_as_an_entra_object_id() {
        when(userRepository.findByEntraObjectId(OTHER_OID)).thenReturn(Optional.of(saved(2L, OTHER_OID)));

        assertThat(userService.get("  " + OTHER_OID.toUpperCase(java.util.Locale.UK) + "  ").id())
            .isEqualTo(2L);
    }

    @Test
    void an_identifier_matching_nobody_should_be_not_found() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.get("99"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void caller_should_be_looked_up_trimmed_and_lowercased() {
        UserEntity found = new UserEntity();
        when(userRepository.findByEntraObjectId(OID)).thenReturn(Optional.of(found));

        assertThat(userService.requireSignedIn("  " + OID.toUpperCase(java.util.Locale.UK) + "  "))
            .isSameAs(found);
    }

    @Test
    void caller_with_no_row_should_be_told_to_sign_in_again() {
        when(userRepository.findByEntraObjectId(OID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.requireSignedIn(OID))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void the_name_prefix_should_pad_the_user_id_to_three_digits() {
        UserEntity user = new UserEntity();
        user.setId(7L);

        assertThat(UserService.namePrefix(user)).isEqualTo("amp-user007-");
    }

    @Test
    void first_sign_in_should_create_an_active_user() {
        when(clockService.now()).thenReturn(NOW);
        when(userRepository.findByEntraObjectId(OID)).thenReturn(Optional.empty());
        when(userRepository.saveAndFlush(any(UserEntity.class))).thenAnswer(call -> withId(call.getArgument(0), 1L));

        UserResponse result = userService.signIn(
            new SessionRequest(OID.toUpperCase(), "joe@example.com", "Joe Bloggs"));

        assertThat(result.id()).isEqualTo(1L);
        assertThat(result.entraObjectId()).isEqualTo(OID);
        assertThat(result.email()).isEqualTo("joe@example.com");
        assertThat(result.name()).isEqualTo("Joe Bloggs");
        assertThat(result.userReference()).isEqualTo("user001");
        assertThat(result.status()).isEqualTo(UserEntity.ACTIVE);
        assertThat(result.createdAt()).isEqualTo(NOW_UTC);
        assertThat(result.lastLoginAt()).isEqualTo(NOW_UTC);
    }

    @Test
    void signing_in_again_should_update_last_login_but_not_created_at() {
        when(clockService.now()).thenReturn(NOW);
        when(userRepository.findByEntraObjectId(OID)).thenReturn(Optional.of(existing(OID)));
        when(userRepository.saveAndFlush(any(UserEntity.class))).thenAnswer(call -> call.getArgument(0));

        UserResponse result = userService.signIn(new SessionRequest(OID, "joe@example.com", "Joseph Bloggs"));

        ArgumentCaptor<UserEntity> saved = ArgumentCaptor.forClass(UserEntity.class);
        verify(userRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getId()).isEqualTo(7L);
        assertThat(saved.getValue().getCreatedAt()).isEqualTo(CREATED);
        assertThat(saved.getValue().getLastLoginAt()).isEqualTo(NOW_UTC);
        assertThat(result.name()).isEqualTo("Joseph Bloggs");
    }

    @Test
    void signing_in_should_tell_the_directory_without_looking_anyone_up() {
        when(clockService.now()).thenReturn(NOW);
        when(userRepository.findByEntraObjectId(OID)).thenReturn(Optional.of(existing(OID)));
        when(userRepository.saveAndFlush(any(UserEntity.class))).thenAnswer(call -> call.getArgument(0));

        userService.signIn(new SessionRequest(OID, "joe@example.com", "Joe"));

        verify(directory).signedIn(new EntraUser(OID, "Joe", "joe@example.com"));
        verifyNoMoreInteractions(directory);
    }

    @Test
    void an_inactive_user_should_throw_403() {
        UserEntity suspended = existing(OID);
        suspended.setStatus("SUSPENDED");
        when(clockService.now()).thenReturn(NOW);
        when(userRepository.findByEntraObjectId(OID)).thenReturn(Optional.of(suspended));

        assertStatus(() -> userService.signIn(new SessionRequest(OID, "joe@example.com", "Joe")),
            HttpStatus.FORBIDDEN);
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void an_object_id_that_is_not_a_guid_should_throw_400_without_touching_the_database() {
        assertStatus(() -> userService.signIn(new SessionRequest("not-an-oid", "joe@example.com", "")),
            HttpStatus.BAD_REQUEST);
        verifyNoInteractions(userRepository);
    }

    @Test
    void losing_a_first_sign_in_race_should_retry_and_update_the_winning_row() {
        when(clockService.now()).thenReturn(NOW);
        when(userRepository.findByEntraObjectId(OID))
            .thenReturn(Optional.empty())
            .thenReturn(Optional.of(existing(OID)));
        when(userRepository.saveAndFlush(any(UserEntity.class)))
            .thenThrow(new DataIntegrityViolationException("duplicate key"))
            .thenAnswer(call -> call.getArgument(0));

        UserResponse result = userService.signIn(new SessionRequest(OID, "joe@example.com", "Joe"));

        assertThat(result.id()).isEqualTo(7L);
        verify(userRepository, times(2)).saveAndFlush(any(UserEntity.class));
    }

    @Test
    void clashing_twice_should_throw_409() {
        when(clockService.now()).thenReturn(NOW);
        when(userRepository.findByEntraObjectId(OID)).thenReturn(Optional.empty());
        when(userRepository.saveAndFlush(any(UserEntity.class)))
            .thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertStatus(() -> userService.signIn(new SessionRequest(OID, "joe@example.com", "Joe")),
            HttpStatus.CONFLICT);
        verify(userRepository, times(2)).saveAndFlush(any(UserEntity.class));
    }

    @Test
    void the_user_reference_should_be_formatted_from_the_id() {
        when(clockService.now()).thenReturn(NOW);
        when(userRepository.findByEntraObjectId(OID)).thenReturn(Optional.empty());
        when(userRepository.saveAndFlush(any(UserEntity.class))).thenAnswer(call -> withId(call.getArgument(0), 7L));

        UserResponse result = userService.signIn(new SessionRequest(OID, "joe@example.com", "Joe"));

        assertThat(result.userReference()).isEqualTo("user007");
        assertThat(result.name()).isEqualTo("Joe");
    }

    private static UserEntity existing(final String oid) {
        UserEntity user = new UserEntity();
        user.setId(7L);
        user.setEntraObjectId(oid);
        user.setStatus(UserEntity.ACTIVE);
        user.setCreatedAt(CREATED);
        user.setLastLoginAt(CREATED);
        return user;
    }

    private static UserEntity saved(final long id, final String oid) {
        return withId(existing(oid), id);
    }

    private static UserEntity withId(final UserEntity user, final long id) {
        user.setId(id);
        return user;
    }

    private static void assertStatus(final org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
                                     final HttpStatus status) {
        assertThatThrownBy(call)
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(status));
    }
}
