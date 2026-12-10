package uk.gov.hmcts.amp.config;

import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import uk.gov.hmcts.amp.integration.TestContainersInitialise;

import static org.assertj.core.api.Assertions.assertThat;

/** Vault names differ per environment, so they're imported by wildcard; naming them silently drops the rest. */
@SpringBootTest(properties = "spring.config.import=optional:configtree:src/integrationTest/resources/vaults/*/")
@ContextConfiguration(initializers = TestContainersInitialise.class)
class MountedVaultIntegrationTest {

    @Autowired
    private EntraProperties entraProperties;

    // This half proves the wildcard is asked for; the next proves it works on this Spring Boot version.
    @Test
    void the_application_should_import_whatever_is_mounted_rather_than_a_list() throws Exception {
        final String yaml = Files.readString(Path.of("src/main/resources/application.yaml"));

        assertThat(yaml).contains("optional:configtree:/mnt/secrets/*/");
    }

    @Test
    void vaults_this_release_has_never_heard_of_should_still_be_read() {
        assertThat(entraProperties.onboardingClientId()).isEqualTo("the-id-from-a-mounted-vault");
        assertThat(entraProperties.onboardingClientSecret()).isEqualTo("the-secret-from-a-mounted-vault");
        assertThat(entraProperties.credentialConfigured()).isTrue();
    }
}
