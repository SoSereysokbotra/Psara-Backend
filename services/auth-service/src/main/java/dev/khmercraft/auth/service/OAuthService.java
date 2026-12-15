package dev.khmercraft.auth.service;

import dev.khmercraft.auth.config.OAuthProperties;
import dev.khmercraft.auth.domain.OAuthAccount;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserRole;
import dev.khmercraft.auth.domain.UserStatus;
import dev.khmercraft.auth.repo.OAuthAccountRepository;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Google authorization-code and Telegram OIDC sign-in (spec §8.4, §20.1). Both flows verify the
 * provider's identity, link or create a local account, start the normal cookie session and redirect
 * to the web app. A provider that is not configured answers {@code 503 OAUTH_NOT_CONFIGURED}.
 *
 * <p>Linking rules: Google links through {@code oauth_accounts (provider, subject)} and falls back to
 * a verified email match; Telegram links through {@code users.telegram_id}. A new account is a
 * verified BUYER with a random password hash, so password login stays impossible until the user sets
 * one. A suspended account cannot sign in through OAuth.
 */
@Service
public class OAuthService {

    private static final String GOOGLE = "GOOGLE";
    private static final String TELEGRAM = "TELEGRAM";
    private static final String USER_REGISTERED = "user.registered.v1";

    private final OAuthProperties properties;
    private final OAuthStateService stateService;
    private final OAuthHttpClient httpClient;
    private final TelegramIdTokenVerifier telegramVerifier;
    private final UserRepository userRepository;
    private final OAuthAccountRepository oauthAccountRepository;
    private final SessionService sessionService;
    private final PasswordEncoder passwordEncoder;
    private final IdGenerator idGenerator;
    private final Outbox outbox;
    private final String webBaseUrl;

    public OAuthService(
            OAuthProperties properties,
            OAuthStateService stateService,
            OAuthHttpClient httpClient,
            TelegramIdTokenVerifier telegramVerifier,
            UserRepository userRepository,
            OAuthAccountRepository oauthAccountRepository,
            SessionService sessionService,
            PasswordEncoder passwordEncoder,
            IdGenerator idGenerator,
            Outbox outbox,
            @Value("${khmercraft.web.base-url}") String webBaseUrl) {
        this.properties = properties;
        this.stateService = stateService;
        this.httpClient = httpClient;
        this.telegramVerifier = telegramVerifier;
        this.userRepository = userRepository;
        this.oauthAccountRepository = oauthAccountRepository;
        this.sessionService = sessionService;
        this.passwordEncoder = passwordEncoder;
        this.idGenerator = idGenerator;
        this.outbox = outbox;
        this.webBaseUrl = stripTrailingSlash(webBaseUrl);
    }

    public String googleAuthorizationUrl(String returnUrl) {
        OAuthProperties.Google config = requireGoogle();
        return UriComponentsBuilder.fromUriString(config.authorizationUri())
                .queryParam("client_id", config.clientId())
                .queryParam("redirect_uri", config.redirectUri())
                .queryParam("response_type", "code")
                .queryParam("scope", config.scope())
                .queryParam("state", stateService.issue(GOOGLE, returnUrl))
                .queryParam("access_type", "online")
                .queryParam("prompt", "select_account")
                .build()
                .encode()
                .toUriString();
    }

    @Transactional
    public Completed completeGoogle(String code, String state, String userAgent, String ip) {
        OAuthProperties.Google config = requireGoogle();
        String returnUrl = stateService.verify(state, GOOGLE);
        if (code == null || code.isBlank()) {
            throw new OAuthFailure("Missing Google authorization code");
        }

        OAuthHttpClient.GoogleTokens tokens = httpClient.exchangeGoogleCode(code, config);
        OAuthHttpClient.GoogleUserInfo info = httpClient.googleUserInfo(tokens.accessToken(), config);
        if (info.email() == null || info.email().isBlank() || !info.emailVerified()) {
            throw new OAuthFailure("Google did not return a verified email");
        }

        User user = linkOrCreateGoogle(info);
        SessionService.Session session = sessionService.start(user, userAgent, ip);
        return new Completed(redirectUrl(returnUrl), session);
    }

    public String telegramAuthorizationUrl(String returnUrl) {
        OAuthProperties.Telegram config = requireTelegram();
        return UriComponentsBuilder.fromUriString(config.authorizationUri())
                .queryParam("client_id", config.clientId())
                .queryParam("redirect_uri", config.redirectUri())
                .queryParam("response_type", "code")
                .queryParam("scope", config.scope())
                .queryParam("state", stateService.issue(TELEGRAM, returnUrl))
                .build()
                .encode()
                .toUriString();
    }

    @Transactional
    public Completed completeTelegram(
            String idToken, String code, String state, String userAgent, String ip) {
        OAuthProperties.Telegram config = requireTelegram();
        String returnUrl = stateService.verify(state, TELEGRAM);
        String resolvedIdToken = idToken;
        if (resolvedIdToken == null || resolvedIdToken.isBlank()) {
            if (code == null || code.isBlank()) {
                throw new OAuthFailure("Missing Telegram authorization payload");
            }
            resolvedIdToken = httpClient.exchangeTelegramCode(code, config);
        }
        TelegramIdTokenVerifier.TelegramIdentity identity =
                telegramVerifier.verify(resolvedIdToken, config);

        User user = linkOrCreateTelegram(identity);
        SessionService.Session session = sessionService.start(user, userAgent, ip);
        return new Completed(redirectUrl(returnUrl), session);
    }

    /** The documented failure redirect target (spec §20.1): {@code /login?oauthError=<provider>}. */
    public String loginErrorUrl(String provider) {
        return "/login?oauthError=" + provider;
    }

    private User linkOrCreateGoogle(OAuthHttpClient.GoogleUserInfo info) {
        Optional<OAuthAccount> linked =
                oauthAccountRepository.findByProviderAndSubject(GOOGLE, info.subject());
        if (linked.isPresent()) {
            return requireActive(findUser(linked.get().getUserId()));
        }

        String email = normalizeEmail(info.email());
        User user = userRepository.findByEmailIgnoreCase(email)
                .orElseGet(() -> createOAuthUser(info.name(), email));
        oauthAccountRepository.saveAndFlush(OAuthAccount.create(
                idGenerator.nextId(), user.getId(), GOOGLE, info.subject(), email));
        return requireActive(user);
    }

    private User linkOrCreateTelegram(TelegramIdTokenVerifier.TelegramIdentity identity) {
        Optional<User> linked = userRepository.findByTelegramId(identity.subject());
        if (linked.isPresent()) {
            return requireActive(linked.get());
        }

        String email = identity.email() == null ? null : normalizeEmail(identity.email());
        if (email == null || email.isBlank()) {
            // TODO(decision): Telegram OIDC can omit the email claim. A local account needs a unique
            // email, and inventing one would be fake data. Default applied: fail the sign-in.
            // See docs/decisions/open-questions.md Q-55.
            throw new OAuthFailure("Telegram did not return an email for a new account");
        }

        User user = userRepository.findByEmailIgnoreCase(email)
                .orElseGet(() -> createOAuthUser(identity.name(), email));
        user.linkTelegramId(identity.subject());
        userRepository.saveAndFlush(user);
        if (oauthAccountRepository.findByProviderAndSubject(TELEGRAM, identity.subject()).isEmpty()) {
            oauthAccountRepository.save(OAuthAccount.create(
                    idGenerator.nextId(), user.getId(), TELEGRAM, identity.subject(), email));
        }
        return requireActive(user);
    }

    private User createOAuthUser(String name, String email) {
        User user = User.newAccount(
                idGenerator.nextId(),
                displayName(name, email),
                email,
                passwordEncoder.encode(UUID.randomUUID().toString()),
                UserRole.BUYER);
        user.markEmailVerified();
        userRepository.saveAndFlush(user);
        outbox.append(new OutboxMessage(
                "user",
                user.getId(),
                USER_REGISTERED,
                new UserRegistered(
                        user.getId(), user.getEmail(), user.getName(), user.getRole().name(), user.getLocale()),
                "user:" + user.getId() + ":registered"));
        return user;
    }

    private User findUser(UUID id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new OAuthFailure("Linked account no longer exists"));
    }

    private static User requireActive(User user) {
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new OAuthFailure("Account is not active");
        }
        return user;
    }

    private OAuthProperties.Google requireGoogle() {
        if (!properties.googleConfigured()) {
            throw new PlatformException(
                    ErrorCode.OAUTH_NOT_CONFIGURED, "Google sign-in is not configured");
        }
        return properties.google();
    }

    private OAuthProperties.Telegram requireTelegram() {
        if (!properties.telegramConfigured()) {
            throw new PlatformException(
                    ErrorCode.OAUTH_NOT_CONFIGURED, "Telegram sign-in is not configured");
        }
        return properties.telegram();
    }

    private String redirectUrl(String returnUrl) {
        return webBaseUrl + returnUrl;
    }

    private static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    private static String displayName(String name, String email) {
        if (name != null && !name.isBlank()) {
            String trimmed = name.trim();
            return trimmed.length() <= 100 ? trimmed : trimmed.substring(0, 100);
        }
        String localPart = email.substring(0, email.indexOf('@'));
        return localPart.length() >= 2 ? localPart : "KhmerCraft User";
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    /** The redirect target plus the session whose cookies the controller sets. */
    public record Completed(String redirectUrl, SessionService.Session session) {
    }

    /** §19.8 payload keys: {@code userId, email, name, role, locale}. */
    public record UserRegistered(UUID userId, String email, String name, String role, String locale) {
    }
}
