package io.kestra.plugin.nebius.auth;

import ai.nebius.pub.iam.v1.ExchangeTokenRequest;
import ai.nebius.pub.iam.v1.TokenExchangeServiceGrpc;
import io.grpc.Channel;
import io.grpc.StatusRuntimeException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

/**
 * Exchanges the service account JWT for a Nebius IAM access token through
 * {@code nebius.iam.v1.TokenExchangeService/Exchange} and caches it until shortly before it expires.
 */
public class TokenProvider {
    static final String GRANT_TYPE = "urn:ietf:params:oauth:grant-type:token-exchange";
    static final String REQUESTED_TOKEN_TYPE = "urn:ietf:params:oauth:token-type:access_token";
    static final String SUBJECT_TOKEN_TYPE = "urn:ietf:params:oauth:token-type:jwt";
    static final Duration REFRESH_MARGIN = Duration.ofMinutes(1);
    static final Duration MIN_REUSE = Duration.ofSeconds(30);
    private static final Duration EXCHANGE_DEADLINE = Duration.ofSeconds(30);

    private final ServiceAccountJwt jwt;
    private final TokenExchangeServiceGrpc.TokenExchangeServiceBlockingStub stub;
    private final Clock clock;

    private String token;
    private Instant refreshAt = Instant.MIN;

    public TokenProvider(ServiceAccountJwt jwt, Channel tokenChannel, Clock clock) {
        this.jwt = jwt;
        this.stub = TokenExchangeServiceGrpc.newBlockingStub(tokenChannel);
        this.clock = clock;
    }

    public synchronized String accessToken() {
        var now = clock.instant();
        if (token != null && now.isBefore(refreshAt)) {
            return token;
        }

        var request = ExchangeTokenRequest.newBuilder()
            .setGrantType(GRANT_TYPE)
            .setRequestedTokenType(REQUESTED_TOKEN_TYPE)
            .setSubjectToken(jwt.sign(now))
            .setSubjectTokenType(SUBJECT_TOKEN_TYPE)
            .build();

        try {
            var response = stub.withDeadlineAfter(EXCHANGE_DEADLINE.toMillis(), TimeUnit.MILLISECONDS).exchange(request);
            if (response.getAccessToken().isBlank()) {
                throw new IllegalStateException("Nebius token exchange returned an empty access token");
            }
            if (!response.getTokenType().isBlank() && !"Bearer".equalsIgnoreCase(response.getTokenType())) {
                throw new IllegalStateException("Nebius token exchange returned unsupported token type '" + response.getTokenType() + "'");
            }
            var lifetime = Duration.ofSeconds(Math.max(response.getExpiresIn(), 0));
            var usable = lifetime.compareTo(REFRESH_MARGIN.multipliedBy(2)) > 0 ? lifetime.minus(REFRESH_MARGIN) : lifetime.dividedBy(2);
            if (usable.compareTo(MIN_REUSE) < 0) {
                // Avoid one exchange per call when the service reports a very short or missing lifetime
                usable = MIN_REUSE;
            }
            this.token = response.getAccessToken();
            this.refreshAt = now.plus(usable);
            return token;
        } catch (StatusRuntimeException e) {
            throw new IllegalStateException(
                "Nebius token exchange failed (" + e.getStatus().getCode() + "): " + e.getStatus().getDescription()
                    + ". Check serviceAccountId, publicKeyId and privateKey.",
                e
            );
        }
    }
}
