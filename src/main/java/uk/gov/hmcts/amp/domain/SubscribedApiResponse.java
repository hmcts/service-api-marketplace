package uk.gov.hmcts.amp.domain;

import uk.gov.hmcts.amp.entity.ApplicationApiEntity;

import java.time.LocalDateTime;

public record SubscribedApiResponse(String shortCode, String title, String productId, String subscriptionName,
                                    LocalDateTime subscribedAt) {
    public static SubscribedApiResponse from(final ApplicationApiEntity subscribed, final String title) {
        return new SubscribedApiResponse(subscribed.getShortCode(), title, subscribed.getProductId(),
            subscribed.getSubscriptionName(), subscribed.getSubscribedAt());
    }
}
