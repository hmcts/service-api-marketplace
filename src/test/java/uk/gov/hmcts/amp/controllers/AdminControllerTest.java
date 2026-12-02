package uk.gov.hmcts.amp.controllers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import uk.gov.hmcts.amp.mappers.ResponseMapper;
import uk.gov.hmcts.amp.mappers.ResponseMapperImpl;
import uk.gov.hmcts.amp.domain.UserResponse;
import uk.gov.hmcts.amp.services.AdminService;
import uk.gov.hmcts.amp.services.AuditEventService;
import uk.gov.hmcts.amp.services.UserService;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminControllerTest {

    private static final String OID = "aaaaaaaa-1111-2222-3333-444444444444";

    @Mock
    private AdminService admin;

    @Mock
    private AuditEventService auditEvents;

    @Mock
    private UserService users;

    @Spy
    private final ResponseMapper mapper = new ResponseMapperImpl();

    @InjectMocks
    private AdminController controller;

    private final UserResponse ada = new UserResponse(1L, "user001", OID, "ada.lovelace@hmcts.net",
        "Ada Lovelace", "ACTIVE", LocalDateTime.of(2026, 1, 1, 9, 0),
        LocalDateTime.of(2026, 10, 16, 9, 0));

    @Test
    void listing_users_should_return_what_the_service_found() {
        when(users.list()).thenReturn(List.of(ada));

        assertThat(controller.listUsers()).containsExactly(mapper.toUser(ada));
    }

    @Test
    void reading_a_user_should_pass_the_identifier_through_untouched() {
        when(users.get("1")).thenReturn(ada);

        assertThat(controller.getUser("1")).isEqualTo(mapper.toUser(ada));
    }
}
