package uk.gov.hmcts.amp.services;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.amp.domain.EntraUser;
import uk.gov.hmcts.amp.domain.SessionRequest;
import uk.gov.hmcts.amp.domain.UserResponse;
import uk.gov.hmcts.amp.entity.UserEntity;
import uk.gov.hmcts.amp.repository.UserRepository;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    private static final Pattern OBJECT_ID =
        Pattern.compile("^[0-9a-fA-F]{8}-([0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}$");
    private static final Pattern ROW_ID = Pattern.compile("^[0-9]{1,18}$");

    private final UserRepository userRepository;
    private final ClockService clockService;
    private final EntraUserDirectory directory;

    // 404 not 401: the caller is signed in; this service just has no row for them.
    public UserEntity requireSignedIn(final String callerObjectId) {
        return userRepository.findByEntraObjectId(callerObjectId.trim().toLowerCase(Locale.UK))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sign in again."));
    }

    // One prefix per person, so their things sort together.
    public static String namePrefix(final UserEntity user) {
        return String.format("amp-user%03d-", user.getId());
    }

    public List<UserResponse> list() {
        final List<UserEntity> found = userRepository.findAll(Sort.by("id"));
        final Map<String, EntraUser> people =
            directory.findAll(found.stream().map(UserEntity::getEntraObjectId).toList());
        return found.stream().map(user -> UserResponse.from(user, people.get(user.getEntraObjectId()))).toList();
    }

    public UserResponse get(final String userId) {
        final UserEntity user = find(userId);
        return UserResponse.from(user, directory.find(user.getEntraObjectId()).orElse(null));
    }

    public UserResponse signIn(final SessionRequest request) {
        final String oid = requireObjectId(request.objectId());
        try {
            return upsert(oid, request);
        } catch (DataIntegrityViolationException first) {
            log.info("Entra sign in for a new user raced another; trying once more");
            try {
                return upsert(oid, request);
            } catch (DataIntegrityViolationException again) {
                log.warn("Entra sign in clashed twice on a unique object id");
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Sign in again.");
            }
        }
    }

    private UserResponse upsert(final String oid, final SessionRequest request) {
        final LocalDateTime now = LocalDateTime.ofInstant(clockService.now(), ZoneOffset.UTC);
        final UserEntity user = userRepository.findByEntraObjectId(oid).orElseGet(() -> newUser(oid, now));
        if (!UserEntity.ACTIVE.equals(user.getStatus())) {
            log.warn("Entra sign in refused for userId {}, which is not active", user.getId());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account is not active.");
        }

        final boolean created = user.getId() == null;
        user.setLastLoginAt(now);
        final UserEntity saved = userRepository.saveAndFlush(user);
        log.info("Entra sign in {} userId {}", created ? "created" : "updated", saved.getId());
        final EntraUser person = new EntraUser(oid, request.name(), request.email());
        directory.signedIn(person);
        return UserResponse.from(saved, person);
    }

    private UserEntity find(final String userId) {
        final String wanted = userId.trim();
        return (ROW_ID.matcher(wanted).matches()
            ? userRepository.findById(Long.valueOf(wanted))
            : userRepository.findByEntraObjectId(wanted.toLowerCase(Locale.UK)))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No user " + wanted + "."));
    }

    private static UserEntity newUser(final String oid, final LocalDateTime now) {
        final UserEntity user = new UserEntity();
        user.setEntraObjectId(oid);
        user.setStatus(UserEntity.ACTIVE);
        user.setCreatedAt(now);
        return user;
    }

    private static String requireObjectId(final String entraObjectId) {
        if (entraObjectId == null || !OBJECT_ID.matcher(entraObjectId).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Not a valid Entra object id.");
        }
        return entraObjectId.toLowerCase(Locale.UK);
    }
}
