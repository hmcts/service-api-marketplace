package uk.gov.hmcts.amp.domain;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.lang.reflect.Constructor;

import static org.assertj.core.api.Assertions.assertThat;

class NotifyEmailTest {

    // These names are metric tags the dashboards filter on, so a renamed class must not change them unnoticed.
    @ParameterizedTest
    @CsvSource({
        "ProductionRequestConsumerEmail, production_request_consumer",
        "ProductionRequestMarketplaceEmail, production_request_marketplace",
        "ProductionRequestPanelEmail, production_request_panel"
    })
    void metric_name_should_come_from_the_class_name(final String template, final String metricName) throws Exception {
        final Constructor<?> constructor =
            Class.forName("uk.gov.hmcts.amp.notify.templates." + template).getDeclaredConstructors()[0];
        final NotifyEmail email = (NotifyEmail) constructor.newInstance(new Object[constructor.getParameterCount()]);

        assertThat(email.getMetricName()).isEqualTo(metricName);
    }
}
