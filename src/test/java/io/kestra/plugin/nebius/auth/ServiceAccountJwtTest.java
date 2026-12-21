package io.kestra.plugin.nebius.auth;

import io.kestra.core.serializers.JacksonMapper;
import io.kestra.plugin.nebius.TestKeys;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServiceAccountJwtTest {
    private static final Instant NOW = Instant.parse("2026-12-21T10:00:00Z");

    @Test
    void signsRs256JwtWithNebiusClaims() throws Exception {
        var jwt = new ServiceAccountJwt(TestKeys.SERVICE_ACCOUNT_ID, TestKeys.PUBLIC_KEY_ID, TestKeys.pkcs8Pem()).sign(NOW);

        var parts = jwt.split("\\.");
        assertThat(parts.length, is(3));
        var header = decode(parts[0]);
        var claims = decode(parts[1]);
        assertThat(header.get("alg"), is("RS256"));
        assertThat(header.get("kid"), is(TestKeys.PUBLIC_KEY_ID));
        assertThat(claims.get("iss"), is(TestKeys.SERVICE_ACCOUNT_ID));
        assertThat(claims.get("sub"), is(TestKeys.SERVICE_ACCOUNT_ID));
        assertThat(claims.get("aud"), is(ServiceAccountJwt.AUDIENCE));
        assertThat(((Number) claims.get("iat")).longValue(), is(NOW.getEpochSecond()));
        assertThat(((Number) claims.get("exp")).longValue(), is(NOW.plus(ServiceAccountJwt.LIFETIME).getEpochSecond()));

        var verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(TestKeys.KEY_PAIR.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertTrue(verifier.verify(Base64.getUrlDecoder().decode(parts[2])));
    }

    @Test
    void acceptsPkcs1KeysAndEscapedNewlines() {
        var fromPkcs8 = new ServiceAccountJwt(TestKeys.SERVICE_ACCOUNT_ID, TestKeys.PUBLIC_KEY_ID, TestKeys.pkcs8Pem()).sign(NOW);
        var fromPkcs1 = new ServiceAccountJwt(TestKeys.SERVICE_ACCOUNT_ID, TestKeys.PUBLIC_KEY_ID, TestKeys.pkcs1Pem()).sign(NOW);
        var escaped = new ServiceAccountJwt(TestKeys.SERVICE_ACCOUNT_ID, TestKeys.PUBLIC_KEY_ID, TestKeys.pkcs8Pem().replace("\n", "\\n")).sign(NOW);

        // RSASSA-PKCS1-v1_5 is deterministic, so the same key yields the same token
        assertThat(fromPkcs1, is(fromPkcs8));
        assertThat(escaped, is(fromPkcs8));
    }

    @Test
    void rejectsInvalidKeysAndBlankIds() {
        var notPem = assertThrows(IllegalArgumentException.class,
            () -> new ServiceAccountJwt(TestKeys.SERVICE_ACCOUNT_ID, TestKeys.PUBLIC_KEY_ID, "not a key"));
        assertThat(notPem.getMessage(), containsString("PEM RSA private key"));

        var badBody = assertThrows(IllegalArgumentException.class,
            () -> new ServiceAccountJwt(TestKeys.SERVICE_ACCOUNT_ID, TestKeys.PUBLIC_KEY_ID,
                "-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----"));
        assertThat(badBody.getMessage(), containsString("not a valid RSA private key"));

        assertThrows(IllegalArgumentException.class, () -> new ServiceAccountJwt(" ", TestKeys.PUBLIC_KEY_ID, TestKeys.pkcs8Pem()));
        assertThrows(IllegalArgumentException.class, () -> new ServiceAccountJwt(TestKeys.SERVICE_ACCOUNT_ID, "", TestKeys.pkcs8Pem()));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> decode(String part) throws Exception {
        return JacksonMapper.ofJson().readValue(Base64.getUrlDecoder().decode(part), Map.class);
    }
}
