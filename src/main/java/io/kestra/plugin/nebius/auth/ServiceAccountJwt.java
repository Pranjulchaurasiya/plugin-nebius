package io.kestra.plugin.nebius.auth;

import io.kestra.core.serializers.JacksonMapper;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds the short-lived RS256 JWT that Nebius exchanges for an IAM access token.
 * Header: {@code kid} = public key ID. Claims: {@code iss} = {@code sub} = service account ID,
 * {@code aud} = the Nebius token service, valid for one minute (same as the official SDKs).
 */
public final class ServiceAccountJwt {
    public static final String AUDIENCE = "token-service.iam.new.nebiuscloud.net";
    static final Duration LIFETIME = Duration.ofMinutes(1);

    private static final String PKCS8_HEADER = "-----BEGIN PRIVATE KEY-----";
    private static final String PKCS8_FOOTER = "-----END PRIVATE KEY-----";
    private static final String PKCS1_HEADER = "-----BEGIN RSA PRIVATE KEY-----";
    private static final String PKCS1_FOOTER = "-----END RSA PRIVATE KEY-----";
    // AlgorithmIdentifier for rsaEncryption (OID 1.2.840.113549.1.1.1) with NULL parameters
    private static final byte[] RSA_ALGORITHM_IDENTIFIER = {
        0x30, 0x0d, 0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x01, 0x05, 0x00
    };

    private final String serviceAccountId;
    private final String publicKeyId;
    private final PrivateKey privateKey;

    public ServiceAccountJwt(String serviceAccountId, String publicKeyId, String privateKeyPem) {
        this.serviceAccountId = requireNonBlank(serviceAccountId, "serviceAccountId");
        this.publicKeyId = requireNonBlank(publicKeyId, "publicKeyId");
        this.privateKey = parsePrivateKey(requireNonBlank(privateKeyPem, "privateKey"));
    }

    public String sign(Instant now) {
        var header = new LinkedHashMap<String, Object>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        header.put("kid", publicKeyId);

        var claims = new LinkedHashMap<String, Object>();
        claims.put("iss", serviceAccountId);
        claims.put("sub", serviceAccountId);
        claims.put("aud", AUDIENCE);
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", now.plus(LIFETIME).getEpochSecond());

        var signingInput = encodeJson(header) + "." + encodeJson(claims);
        try {
            var signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(privateKey);
            signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + base64Url(signer.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to sign the Nebius service account JWT", e);
        }
    }

    static PrivateKey parsePrivateKey(String pem) {
        // Secrets are often stored with escaped newlines
        var normalized = pem.replace("\\n", "\n").trim();
        byte[] pkcs8;
        if (normalized.contains(PKCS1_HEADER)) {
            pkcs8 = wrapPkcs1(decodePem(normalized, PKCS1_HEADER, PKCS1_FOOTER));
        } else if (normalized.contains(PKCS8_HEADER)) {
            pkcs8 = decodePem(normalized, PKCS8_HEADER, PKCS8_FOOTER);
        } else {
            throw new IllegalArgumentException(
                "privateKey must be a PEM RSA private key ('" + PKCS8_HEADER + "' or '" + PKCS1_HEADER + "')"
            );
        }
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("privateKey is not a valid RSA private key", e);
        }
    }

    private static byte[] decodePem(String pem, String header, String footer) {
        var start = pem.indexOf(header);
        var end = pem.indexOf(footer);
        if (start < 0 || end < start) {
            throw new IllegalArgumentException("privateKey PEM is malformed: missing '" + footer + "'");
        }
        var body = pem.substring(start + header.length(), end).replaceAll("\\s", "");
        try {
            return Base64.getDecoder().decode(body);
        } catch (IllegalArgumentException e) {
            // No cause: the decoder's message quotes a character of the key
            throw new IllegalArgumentException("privateKey PEM body is not valid base64");
        }
    }

    // PKCS#8 PrivateKeyInfo ::= SEQUENCE { version INTEGER 0, algorithm AlgorithmIdentifier, privateKey OCTET STRING }
    private static byte[] wrapPkcs1(byte[] pkcs1) {
        var body = new ByteArrayOutputStream();
        body.writeBytes(new byte[]{0x02, 0x01, 0x00});
        body.writeBytes(RSA_ALGORITHM_IDENTIFIER);
        body.write(0x04);
        writeDerLength(body, pkcs1.length);
        body.writeBytes(pkcs1);

        var out = new ByteArrayOutputStream();
        out.write(0x30);
        writeDerLength(out, body.size());
        out.writeBytes(body.toByteArray());
        return out.toByteArray();
    }

    private static void writeDerLength(ByteArrayOutputStream out, int length) {
        if (length < 0x80) {
            out.write(length);
            return;
        }
        var bytes = 0;
        for (var remaining = length; remaining > 0; remaining >>= 8) {
            bytes++;
        }
        out.write(0x80 | bytes);
        for (var i = bytes - 1; i >= 0; i--) {
            out.write((length >> (8 * i)) & 0xff);
        }
    }

    private static String encodeJson(Map<String, Object> value) {
        try {
            return base64Url(JacksonMapper.ofJson().writeValueAsBytes(value));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize the Nebius JWT", e);
        }
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String requireNonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required and rendered to an empty value");
        }
        return value.trim();
    }
}
