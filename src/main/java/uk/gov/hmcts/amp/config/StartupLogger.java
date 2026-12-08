package uk.gov.hmcts.amp.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.info.GitProperties;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.amp.notify.EmailMask;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class StartupLogger {

    private final Environment environment;
    private final Optional<BuildProperties> buildProperties;
    private final Optional<GitProperties> gitProperties;
    private final ApimProperties apimProperties;
    private final EntraProperties entraProperties;
    private final NotifyProperties notifyProperties;

    @EventListener(ApplicationReadyEvent.class)
    public void logConfiguration() {
        log.info("Build: {}", buildSettings());
        log.info("Database: {}", databaseSettings());
        log.info("API Management: {}", apimSettings());
        log.info("Entra: {}", entraSettings());
        log.info("Notify: {}", notifySettings());
    }

    /** Which build is running, read from the files the gradle build writes beside the classes. */
    String buildSettings() {
        if (buildProperties.isEmpty() && gitProperties.isEmpty()) {
            return "not recorded; this was not built by the gradle build";
        }
        return "built %s from %s %s".formatted(
            buildProperties.map(BuildProperties::getTime).map(Object::toString).orElse("at an unknown time"),
            gitProperties.map(GitProperties::getBranch).orElse("an unknown branch"),
            gitProperties.map(GitProperties::getShortCommitId).orElse("")).trim();
    }

    String databaseSettings() {
        return "%s as %s, password %s".formatted(
            environment.getProperty("spring.datasource.url"),
            environment.getProperty("spring.datasource.username"),
            whetherSet(environment.getProperty("spring.datasource.password")));
    }

    String apimSettings() {
        return "%s in %s, subscription %s, tenant %s".formatted(
            apimProperties.serviceName(), apimProperties.resourceGroup(),
            apimProperties.subscriptionId(), apimProperties.tenantId());
    }

    String entraSettings() {
        return "tenant %s, onboarding %s, onboarding secret %s, resource apps %s".formatted(
            entraProperties.tenantId(), entraProperties.onboardingClientId(),
            whetherSet(entraProperties.onboardingClientSecret()), resourceApps());
    }

    String notifySettings() {
        return "api key %s, base url %s, environment %s, email links to %s, %s".formatted(
            whetherSet(notifyProperties.apiKey()), notifyProperties.baseUrl(),
            notifyProperties.environmentName(), linkTarget(), recipients());
    }

    /** An environment that names no web app links every email to sandbox instead. */
    private String linkTarget() {
        final String marketplace = notifyProperties.marketplace();
        return marketplace.isEmpty() ? "NOT SET" : marketplace;
    }

    /** Naming inboxes that are not being written to reads as though they are. */
    private String recipients() {
        if (notifyProperties.redirectingToRequester()) {
            return "review and team emails to the requester";
        }
        return "review emails to %s, team emails to %s".formatted(
            masked(notifyProperties.reviewers()), masked(notifyProperties.ampTeam()));
    }

    private static List<String> masked(final List<String> inboxes) {
        return inboxes.stream().map(EmailMask::masked).toList();
    }

    private String resourceApps() {
        Map<String, String> configured = entraProperties.resourceAppIds();
        return configured == null ? "{}" : new TreeMap<>(configured).toString();
    }

    private static String whetherSet(final String secret) {
        return secret == null || secret.isBlank() || "NOT_SET".equals(secret) ? "NOT SET" : "set";
    }
}
