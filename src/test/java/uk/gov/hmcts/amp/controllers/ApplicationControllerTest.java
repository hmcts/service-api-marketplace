package uk.gov.hmcts.amp.controllers;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import uk.gov.hmcts.amp.mappers.ResponseMapper;
import uk.gov.hmcts.amp.mappers.ResponseMapperImpl;
import uk.gov.hmcts.amp.domain.ApiAccess;
import uk.gov.hmcts.amp.domain.ApplicationRequest;
import uk.gov.hmcts.amp.domain.ApplicationResponse;
import uk.gov.hmcts.amp.openapi.model.Application;
import uk.gov.hmcts.amp.domain.SubscribedApiResponse;
import uk.gov.hmcts.amp.services.ApplicationService;
import uk.gov.hmcts.amp.services.SignedInCaller;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ApplicationControllerTest {

    private static final String OID = "aaaaaaaa-1111-2222-3333-444444444444";
    private static final String CLIENT_ID = "22222222-2222-2222-2222-222222222222";

    @Mock
    private ApplicationService applications;

    @Spy
    private final ResponseMapper mapper = new ResponseMapperImpl();

    @Mock
    private SignedInCaller caller;

    @InjectMocks
    private ApplicationController controller;

    @BeforeEach
    void signedInAsOid() {
        when(caller.objectId()).thenReturn(OID);
    }

    private final ApplicationResponse response = new ApplicationResponse(1L, CLIENT_ID, "a-tenant", "Case Viewer",
        "case-viewer", "the", LocalDateTime.of(2028, 10, 15, 12, 0), LocalDateTime.of(2026, 10, 15, 12, 0),
        List.of(new SubscribedApiResponse("slc", "Scheduling and Listing", "cp-crime-schedulingandlisting",
            "amp-user001-case-viewer-slc", LocalDateTime.of(2026, 10, 15, 12, 1))),
        true, null);

    @Test
    void listing_should_return_what_the_service_found_for_that_user() {
        when(applications.list(OID)).thenReturn(List.of(response));

        assertThat(controller.listApplications()).containsExactly(mapper.toApplication(response));
    }

    @Test
    void listing_should_carry_each_applications_apis_and_whether_access_is_set_up() {
        when(applications.list(OID)).thenReturn(List.of(response));

        Application listed = controller.listApplications().getFirst();

        assertThat(listed.getAccessGranted()).isTrue();
        assertThat(listed.getApis()).singleElement().satisfies(api -> {
            assertThat(api.getShortCode()).isEqualTo("slc");
            assertThat(api.getTitle()).isEqualTo("Scheduling and Listing");
            assertThat(api.getProductId()).isEqualTo("cp-crime-schedulingandlisting");
            assertThat(api.getSubscriptionName()).isEqualTo("amp-user001-case-viewer-slc");
            assertThat(api.getSubscribedAt()).isEqualTo(LocalDateTime.of(2026, 10, 15, 12, 1));
        });
    }

    @Test
    void reading_one_should_pass_the_user_and_the_client_id_through() {
        when(applications.get(OID, CLIENT_ID)).thenReturn(response);

        assertThat(controller.getApplication(CLIENT_ID)).isEqualTo(mapper.toApplication(response));
    }

    @Test
    void creating_should_pass_the_user_and_the_request_through() {
        ApplicationRequest request = new ApplicationRequest("Case Viewer", List.of());
        when(applications.create(OID, request)).thenReturn(response.withSecret("shown-once"));

        assertThat(controller.createApplication(request).getClientSecret()).isEqualTo("shown-once");
        verify(applications).create(OID, request);
    }

    @Test
    void granting_access_should_delegate_with_the_short_code() {
        controller.grantRole(CLIENT_ID, new ApiAccess("slc"));

        verify(applications).grantAccess(OID, CLIENT_ID, "slc");
    }

    @Test
    void revoking_access_should_delegate_with_the_short_code() {
        controller.revokeRole(CLIENT_ID, "slc");

        verify(applications).revokeAccess(OID, CLIENT_ID, "slc");
    }

    @Test
    void deleting_should_delegate_by_user_and_client_id() {
        controller.deleteApplication(CLIENT_ID);

        verify(applications).delete(OID, CLIENT_ID);
    }
}
