package io.kestra.plugin.nebius;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;

/** An RSA key pair generated in memory for each test run, exposed as PEM like a Nebius authorized key. */
public final class TestKeys {
    public static final String SERVICE_ACCOUNT_ID = "serviceaccount-test";
    public static final String PUBLIC_KEY_ID = "publickey-test";
    public static final KeyPair KEY_PAIR = generate();
    // PrivateKeyInfo header in front of the PKCS#1 key for a 2048-bit RSA key
    private static final int PKCS8_PREFIX_LENGTH = 26;

    private TestKeys() {
    }

    public static String pkcs8Pem() {
        return pem("PRIVATE KEY", KEY_PAIR.getPrivate().getEncoded());
    }

    public static String pkcs1Pem() {
        var pkcs8 = KEY_PAIR.getPrivate().getEncoded();
        return pem("RSA PRIVATE KEY", Arrays.copyOfRange(pkcs8, PKCS8_PREFIX_LENGTH, pkcs8.length));
    }

    private static String pem(String type, byte[] der) {
        var body = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der);
        return "-----BEGIN " + type + "-----\n" + body + "\n-----END " + type + "-----\n";
    }

    private static KeyPair generate() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
