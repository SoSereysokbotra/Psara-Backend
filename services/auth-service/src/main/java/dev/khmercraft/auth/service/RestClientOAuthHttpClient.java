package dev.khmercraft.auth.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import dev.khmercraft.auth.config.OAuthProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Default {@link OAuthHttpClient}: Google token/userinfo calls and the Telegram JWKS fetch. */
@Component
public class RestClientOAuthHttpClient implements OAuthHttpClient {

    private final RestClient restClient;

    public RestClientOAuthHttpClient(RestClient.Builder builder) {
        this.restClient = builder.build();
    }

    @Override
    public GoogleTokens exchangeGoogleCode(String code, OAuthProperties.Google config) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("code", code);
        form.add("client_id", config.clientId());
        form.add("client_secret", config.clientSecret());
        form.add("redirect_uri", config.redirectUri());
        form.add("grant_type", "authorization_code");
        try {
            GoogleTokenResponse response = restClient.post()
                    .uri(config.tokenUri())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(GoogleTokenResponse.class);
            if (response == null || response.accessToken() == null || response.accessToken().isBlank()) {
                throw new OAuthFailure("Google token exchange returned no access token");
            }
            return new GoogleTokens(response.accessToken(), response.idToken());
        } catch (RestClientException exception) {
            throw new OAuthFailure("Google token exchange failed", exception);
        }
    }

    @Override
    public GoogleUserInfo googleUserInfo(String accessToken, OAuthProperties.Google config) {
        try {
            GoogleUserInfoResponse response = restClient.get()
                    .uri(config.userInfoUri())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .retrieve()
                    .body(GoogleUserInfoResponse.class);
            if (response == null || response.sub() == null || response.sub().isBlank()) {
                throw new OAuthFailure("Google userinfo returned no subject");
            }
            return new GoogleUserInfo(
                    response.sub(),
                    response.email(),
                    Boolean.TRUE.equals(response.emailVerified()),
                    response.name());
        } catch (RestClientException exception) {
            throw new OAuthFailure("Google userinfo request failed", exception);
        }
    }

    @Override
    public String exchangeTelegramCode(String code, OAuthProperties.Telegram config) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("code", code);
        form.add("client_id", config.clientId());
        if (config.clientSecret() != null && !config.clientSecret().isBlank()) {
            form.add("client_secret", config.clientSecret());
        }
        form.add("redirect_uri", config.redirectUri());
        form.add("grant_type", "authorization_code");
        try {
            TelegramTokenResponse response = restClient.post()
                    .uri(config.tokenUri())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(TelegramTokenResponse.class);
            if (response == null || response.idToken() == null || response.idToken().isBlank()) {
                throw new OAuthFailure("Telegram token exchange returned no id_token");
            }
            return response.idToken();
        } catch (RestClientException exception) {
            throw new OAuthFailure("Telegram token exchange failed", exception);
        }
    }

    @Override
    public String telegramJwks(OAuthProperties.Telegram config) {
        try {
            String body = restClient.get().uri(config.jwksUri()).retrieve().body(String.class);
            if (body == null || body.isBlank()) {
                throw new OAuthFailure("Telegram JWKS response was empty");
            }
            return body;
        } catch (RestClientException exception) {
            throw new OAuthFailure("Telegram JWKS request failed", exception);
        }
    }

    private record GoogleTokenResponse(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("id_token") String idToken) {
    }

    private record GoogleUserInfoResponse(
            String sub,
            String email,
            @JsonProperty("email_verified") Boolean emailVerified,
            String name) {
    }

    private record TelegramTokenResponse(@JsonProperty("id_token") String idToken) {
    }
}
