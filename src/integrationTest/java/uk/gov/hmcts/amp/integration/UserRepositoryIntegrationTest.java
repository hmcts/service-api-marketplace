package uk.gov.hmcts.amp.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ContextConfiguration;
import uk.gov.hmcts.amp.entity.UserEntity;
import uk.gov.hmcts.amp.repository.ApplicationApiRepository;
import uk.gov.hmcts.amp.repository.ApplicationRepository;
import uk.gov.hmcts.amp.repository.UserRepository;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ContextConfiguration(initializers = TestContainersInitialise.class)
class UserRepositoryIntegrationTest {

    private static final String OID = "aaaaaaaa-1111-2222-3333-444444444444";
    private static final String OTHER_OID = "bbbbbbbb-1111-2222-3333-444444444444";

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ApplicationApiRepository applicationApis;

    @Autowired
    private ApplicationRepository applications;

    @BeforeEach
    void startWithNoUsers() {
        applicationApis.deleteAll();
        applications.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void saving_a_user_should_persist_it_with_a_generated_id() {
        UserEntity saved = userRepository.saveAndFlush(user(OID));

        assertThat(saved.getId()).isNotNull();
        assertThat(userRepository.existsById(saved.getId())).isTrue();
    }

    @Test
    void getting_a_user_by_entra_object_id_should_return_them() {
        userRepository.saveAndFlush(user(OID));

        Optional<UserEntity> found = userRepository.findByEntraObjectId(OID);

        assertThat(found).isPresent();
        assertThat(found.get().getStatus()).isEqualTo(UserEntity.ACTIVE);
    }

    @Test
    void getting_an_unknown_user_should_return_empty() {
        assertThat(userRepository.findByEntraObjectId(OID)).isEmpty();
    }

    @Test
    void saving_two_users_with_no_name_or_email_should_be_accepted() {
        userRepository.saveAndFlush(user(OID));
        userRepository.saveAndFlush(user(OTHER_OID));

        assertThat(userRepository.count()).isEqualTo(2);
    }

    @Test
    void saving_a_second_user_with_the_same_entra_object_id_should_be_rejected() {
        userRepository.saveAndFlush(user(OID));

        assertThatThrownBy(() -> userRepository.saveAndFlush(user(OID)))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static UserEntity user(final String oid) {
        LocalDateTime now = LocalDateTime.of(2026, 10, 15, 9, 0);
        UserEntity user = new UserEntity();
        user.setEntraObjectId(oid);
        user.setStatus(UserEntity.ACTIVE);
        user.setCreatedAt(now);
        user.setLastLoginAt(now);
        return user;
    }
}
