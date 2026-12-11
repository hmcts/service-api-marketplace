package uk.gov.hmcts.amp.domain;

import uk.gov.hmcts.amp.entity.ProductionRequestEntity;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** applicationName is copied at request time, so the request still reads once the application is deleted. */
public record ProductionAccessDetail(String reference, String status, LocalDateTime submittedAt,
                                     String applicationName, String clientId, String organisation,
                                     LocalDate goLiveDate, String callVolume,
                                     String dataRequest, String proposedOutputs,
                                     String organisationType, List<String> dataRecipients,
                                     String dataRecipientsExplanation, String dataCombined,
                                     String dataCombinedDescription) {

    public static ProductionAccessDetail from(final ProductionRequestEntity request) {
        return new ProductionAccessDetail(request.getReference(), request.getStatus(),
            request.getSubmittedAt(), request.getApplicationName(),
            request.getApplication() == null ? null : request.getApplication().getClientId(),
            request.getOrganisation(), request.getGoLiveDate(), request.getCallVolume(),
            request.getDataRequest(), request.getProposedOutputs(),
            request.getOrganisationType(), request.getDataRecipients(),
            request.getDataRecipientsExplanation(), request.getDataCombined(),
            request.getDataCombinedDescription());
    }
}
