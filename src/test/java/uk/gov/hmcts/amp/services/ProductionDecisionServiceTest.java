package uk.gov.hmcts.amp.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.domain.ProductionDecisionRequest;
import uk.gov.hmcts.amp.entity.ProductionRequestEntity;
import uk.gov.hmcts.amp.entity.UserEntity;
import uk.gov.hmcts.amp.repository.ProductionRequestRepository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductionDecisionServiceTest {

    private static final String REFERENCE = "AMP-ABCD2345";
    private static final String ADMIN_OID = "AAAAAAAA-1111-2222-3333-444444444444";
    private static final Instant DECIDED_AT = Instant.parse("2026-12-08T14:02:11Z");

    @Mock
    private ProductionRequestRepository requests;

    @Mock
    private AdminService admin;

    @Mock
    private ClockService clockService;

    @InjectMocks
    private ProductionDecisionService service;

    @Test
    void approving_a_request_should_store_the_decision_with_who_decided_and_when() {
        givenASubmittedRequest();

        service.recordDecision(REFERENCE, new ProductionDecisionRequest("APPROVED", "  Approved.  "), ADMIN_OID);

        final ArgumentCaptor<ProductionRequestEntity> stored =
            ArgumentCaptor.forClass(ProductionRequestEntity.class);
        verify(requests).saveAndFlush(stored.capture());
        assertThat(stored.getValue().getStatus()).isEqualTo("APPROVED");
        assertThat(stored.getValue().getDecisionMessage()).isEqualTo("Approved.");
        assertThat(stored.getValue().getDecidedBy()).isEqualTo(ADMIN_OID.toLowerCase(Locale.UK));
        assertThat(stored.getValue().getDecidedAt()).isEqualTo(LocalDateTime.of(2026, 12, 8, 14, 2, 11));
    }

    @Test
    void decision_with_no_message_should_be_stored_as_nothing_rather_than_as_blank() {
        final ProductionRequestEntity request = givenASubmittedRequest();

        service.recordDecision(REFERENCE, new ProductionDecisionRequest("IN_REVIEW", "   "), ADMIN_OID);

        assertThat(request.getDecisionMessage()).isNull();
    }

    @Test
    void recorded_decision_should_be_answered_with_the_request_as_it_now_stands() {
        givenASubmittedRequest();

        service.recordDecision(REFERENCE, new ProductionDecisionRequest("DECLINED", "Too broad."), ADMIN_OID);

        verify(admin).getProductionRequest(REFERENCE);
    }

    @Test
    void deciding_a_request_that_is_not_there_should_be_not_found() {
        when(requests.findByReference(REFERENCE)).thenReturn(Optional.empty());

        assertThatThrownBy(() ->
            service.recordDecision(REFERENCE, new ProductionDecisionRequest("APPROVED", null), ADMIN_OID))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("404");

        verify(requests, never()).saveAndFlush(any());
    }

    private ProductionRequestEntity givenASubmittedRequest() {
        final UserEntity user = new UserEntity();
        user.setId(1L);
        user.setEmail("ada.lovelace@hmcts.net");
        user.setFirstName("Ada");
        user.setLastName("Lovelace");

        final ProductionRequestEntity request = new ProductionRequestEntity();
        request.setUser(user);
        request.setApplicationName("Case Viewer");
        request.setReference(REFERENCE);
        request.setStatus(ProductionRequestEntity.SUBMITTED);
        request.setSubmittedAt(LocalDateTime.of(2026, 10, 19, 11, 0));

        when(requests.findByReference(REFERENCE)).thenReturn(Optional.of(request));
        when(requests.saveAndFlush(any())).thenAnswer(saved -> saved.getArgument(0));
        when(clockService.now()).thenReturn(DECIDED_AT);
        return request;
    }
}
