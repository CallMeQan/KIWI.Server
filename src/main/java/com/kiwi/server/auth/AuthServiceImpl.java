package com.kiwi.server.auth;

import com.kiwi.server.auth.records.AuthenticatedUser;
import com.kiwi.server.auth.records.LoginResult;
import com.kiwi.server.auth.records.ParsedToken;
import com.kiwi.server.auth.records.UserAccount;
import com.kiwi.server.auth.services.PasswordHasher;
import com.kiwi.server.auth.services.TokenService;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.AuthSessionDao;
import com.kiwi.server.dao.KeyBundleDao;
import com.kiwi.server.dao.ProfileDao;
import com.kiwi.server.dao.UserDao;
import com.kiwi.server.exception.UnauthorizedException;
import com.kiwi.server.model.AuthSession;
import com.kiwi.server.model.KeyBundle;
import com.kiwi.server.model.Profile;
import com.kiwi.server.model.User;
import com.kiwi.server.service.KeyValidator;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AuthServiceImpl implements AuthService {
    private static final Logger logger = LoggerFactory.getLogger(AuthServiceImpl.class);
    private static final String INVALID_CREDENTIALS = "Invalid username or password";
    private static final String AUTHENTICATION_REQUIRED = "Authentication required";
    private static final String DUMMY_PASSWORD = "dummy-password-for-timing";

    private final Database database;
    private final UserDao userDao;
    private final ProfileDao profileDao;
    private final KeyBundleDao keyBundleDao;
    private final AuthSessionDao sessionDao;
    private final PasswordHasher passwordHasher;
    private final TokenService tokenService;
    private final long tokenTtlMinutes;
    private final Clock clock;
    private final String dummyHash;
    private volatile AuthSessionListener sessionListener = AuthSessionListener.NOOP;

    public AuthServiceImpl(Database database, UserDao userDao, ProfileDao profileDao,
                           KeyBundleDao keyBundleDao, AuthSessionDao sessionDao,
                           PasswordHasher passwordHasher, TokenService tokenService,
                           long tokenTtlMinutes) {
        this(database, userDao, profileDao, keyBundleDao, sessionDao, passwordHasher,
                tokenService, tokenTtlMinutes, Clock.systemUTC());
    }

    AuthServiceImpl(Database database, UserDao userDao, ProfileDao profileDao,
                    KeyBundleDao keyBundleDao, AuthSessionDao sessionDao,
                    PasswordHasher passwordHasher, TokenService tokenService,
                    long tokenTtlMinutes, Clock clock) {
        this.database = database;
        this.userDao = userDao;
        this.profileDao = profileDao;
        this.keyBundleDao = keyBundleDao;
        this.sessionDao = sessionDao;
        this.passwordHasher = passwordHasher;
        this.tokenService = tokenService;
        if (tokenTtlMinutes <= 0) {
            throw new IllegalArgumentException("Token TTL must be positive");
        }
        this.tokenTtlMinutes = tokenTtlMinutes;
        this.clock = clock;
        this.dummyHash = passwordHasher.hash(DUMMY_PASSWORD);
    }

    public void setSessionListener(AuthSessionListener listener) {
        this.sessionListener = listener == null ? AuthSessionListener.NOOP : listener;
    }

    @Override
    public LoginResult register(String username, String password,
                                String encryptionPublicKey,
                                String identitySigningPublicKey) {
        String normalizedUsername = AuthValidator.requireValidUsername(username);
        AuthValidator.requireValidPassword(password);
        KeyValidator.requireValid(encryptionPublicKey, identitySigningPublicKey);
        String passwordHash = passwordHasher.hash(password);

        Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plus(tokenTtlMinutes, ChronoUnit.MINUTES);
        UUID sessionId = UUID.randomUUID();

        User user = database.inTransaction(connection -> {
            User created = userDao.insert(new User(normalizedUsername, passwordHash));
            profileDao.insertEmpty(created.getId());
            KeyBundle bundle = new KeyBundle();
            bundle.setUserId(created.getId());
            bundle.setEncryptionPublicKey(encryptionPublicKey);
            bundle.setIdentitySigningPublicKey(identitySigningPublicKey);
            keyBundleDao.upsert(bundle);
            sessionDao.revokeAllActive(created.getId(), issuedAt);
            sessionDao.insert(new AuthSession(sessionId, created.getId(),
                    issuedAt, expiresAt));
            return created;
        });

        String token;
        try {
            token = tokenService.issue(user.getId(), user.getUsername(), sessionId,
                    issuedAt, expiresAt);
        } catch (RuntimeException e) {
            try {
                sessionDao.revoke(sessionId, user.getId(), clock.instant());
            } catch (RuntimeException revokeFailure) {
                e.addSuppressed(revokeFailure);
            }
            throw e;
        }
        return new LoginResult(user, token, issuedAt, expiresAt, sessionId);
    }

    @Override
    public LoginResult login(String username, String password) {
        if (password == null || AuthValidator.exceedsBcryptLimit(password)) {
            throw invalidCredentials();
        }

        String normalizedUsername = AuthValidator.normalizeLoginUsername(username);
        User user = userDao.findByUsername(normalizedUsername).orElse(null);
        if (user == null || user.isDeleted()) {
            verifyDummyPassword(password);
            throw invalidCredentials();
        }
        if (!passwordHasher.verify(password, user.getPasswordHash())) {
            throw invalidCredentials();
        }

        Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plus(tokenTtlMinutes, ChronoUnit.MINUTES);
        UUID sessionId = UUID.randomUUID();

        LoginState state = database.inTransaction(connection -> {
            User current = userDao.lockById(user.getId())
                    .orElseThrow(() -> invalidCredentials());
            if (current.isDeleted()) {
                throw invalidCredentials();
            }
            UUID revokedSessionId = sessionDao.findActiveByUserId(current.getId())
                    .map(session -> session.getSessionId())
                    .orElse(null);
            sessionDao.revokeAllActive(current.getId(), issuedAt);
            sessionDao.insert(new AuthSession(sessionId, current.getId(),
                    issuedAt, expiresAt));
            return new LoginState(current, revokedSessionId);
        });
        User locked = state.getUser();
        if (state.getRevokedSessionId() != null) {
            onSessionRevoked(locked.getId(), state.getRevokedSessionId());
        }

        String token;
        try {
            token = tokenService.issue(locked.getId(), locked.getUsername(), sessionId,
                    issuedAt, expiresAt);
        } catch (RuntimeException e) {
            try {
                sessionDao.revoke(sessionId, locked.getId(), clock.instant());
            } catch (RuntimeException revokeFailure) {
                e.addSuppressed(revokeFailure);
            }
            throw e;
        }

        return new LoginResult(locked, token, issuedAt, expiresAt, sessionId);
    }

    @Override
    public AuthenticatedUser authenticate(String token) {
        ParsedToken parsed = tokenService.parse(token);
        sessionDao.findActive(parsed.getSessionId(), parsed.getUserId())
                .orElseThrow(() -> authenticationRequired());
        User user = userDao.findById(parsed.getUserId())
                .filter(candidate -> !candidate.isDeleted())
                .orElseThrow(() -> authenticationRequired());
        return new AuthenticatedUser(user.getId(), user.getUsername(),
                parsed.getSessionId(), parsed.getExpiresAt());
    }

    @Override
    public UserAccount getAccount(long userId) {
        User user = userDao.findById(userId)
                .filter(candidate -> !candidate.isDeleted())
                .orElseThrow(() -> authenticationRequired());
        Profile profile = profileDao.findByUserId(userId).orElse(null);
        return new UserAccount(user, profile);
    }

    @Override
    public void logout(long userId, UUID sessionId) {
        if (sessionId != null) {
            sessionDao.revoke(sessionId, userId, clock.instant());
            onSessionRevoked(userId, sessionId);
        }
    }

    private void onSessionRevoked(long userId, UUID sessionId) {
        try {
            sessionListener.onSessionRevoked(userId, sessionId);
        } catch (RuntimeException e) {
            logger.warn("Session revocation listener failed userId={} error={}",
                    userId, e.getClass().getSimpleName());
        }
    }

    private static final class LoginState {
        private final User user;
        private final UUID revokedSessionId;

        public LoginState(User user, UUID revokedSessionId) {
            this.user = user;
            this.revokedSessionId = revokedSessionId;
        }

        public User getUser() {
            return user;
        }

        public UUID getRevokedSessionId() {
            return revokedSessionId;
        }
    }

    private void verifyDummyPassword(String password) {
        if (!AuthValidator.exceedsBcryptLimit(password)) {
            passwordHasher.verify(password, dummyHash);
        }
    }

    private static UnauthorizedException invalidCredentials() {
        return new UnauthorizedException(INVALID_CREDENTIALS);
    }

    private static UnauthorizedException authenticationRequired() {
        return new UnauthorizedException(AUTHENTICATION_REQUIRED);
    }
}
