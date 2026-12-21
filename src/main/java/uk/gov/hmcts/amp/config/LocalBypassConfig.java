package uk.gov.hmcts.amp.config;

import com.azure.resourcemanager.apimanagement.ApiManagementManager;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import uk.gov.hmcts.amp.metrics.DependencyMetrics;
import uk.gov.hmcts.amp.services.ApimSubscriptionKeyService;
import uk.gov.hmcts.amp.services.EntraAppRegistrationService;
import uk.gov.hmcts.amp.services.EntraUserDirectory;
import uk.gov.hmcts.amp.services.LocalApimSubscriptionKeyService;
import uk.gov.hmcts.amp.services.LocalEntraAppRegistrationService;
import uk.gov.hmcts.amp.services.LocalEntraUserDirectory;
import uk.gov.hmcts.amp.services.UserService;

/** Local only: nothing it issues works against the real gateway. */
@Slf4j
@Configuration
@ConditionalOnProperty(name = "local-bypass.enabled", havingValue = "true")
public class LocalBypassConfig {

    @Bean
    @Primary
    public EntraAppRegistrationService localEntraAppRegistrationService(final GraphServiceClient graph,
                                                                        final EntraProperties config,
                                                                        final DependencyMetrics metrics) {
        log.warn("ENTRA_BYPASS is on: Entra application registration is faked in memory. Local use only.");
        return new LocalEntraAppRegistrationService(graph, config, metrics);
    }

    @Bean
    @Primary
    public EntraUserDirectory localEntraUserDirectory(final GraphServiceClient graph,
                                                      final DependencyMetrics metrics) {
        log.warn("ENTRA_BYPASS is on: user names and email addresses come from sign-in tokens. Local use only.");
        return new LocalEntraUserDirectory(graph, metrics);
    }

    @Bean
    @Primary
    public ApimSubscriptionKeyService localApimSubscriptionKeyService(final ApiManagementManager apim,
                                                                      final UserService users,
                                                                      final ApimProperties apimProperties,
                                                                      final DependencyMetrics metrics) {
        log.warn("ENTRA_BYPASS is on: APIM subscription keys are faked in memory. Local use only.");
        return new LocalApimSubscriptionKeyService(apim, users, apimProperties, metrics);
    }
}
