package io.kestra.plugin.nebius;

/** Schema texts shared by {@link AbstractNebiusTask} and the trigger, which cannot extend it. */
public final class ConnectionDocs {
    public static final String SERVICE_ACCOUNT_ID_TITLE = "Service account ID";
    public static final String SERVICE_ACCOUNT_ID = """
        ID of the Nebius service account the authorized key belongs to, e.g. `serviceaccount-e00...`.
        """;

    public static final String PUBLIC_KEY_ID_TITLE = "Public key ID";
    public static final String PUBLIC_KEY_ID = """
        ID of the service account's authorized key (public key), e.g. `publickey-e00...`. Sent as the JWT `kid` header.
        """;

    public static final String PRIVATE_KEY_TITLE = "Private key";
    public static final String PRIVATE_KEY = """
        PEM-encoded RSA private key of the authorized key (`BEGIN PRIVATE KEY` or `BEGIN RSA PRIVATE KEY`).
        Store it as a secret and reference it with `{{ secret('NEBIUS_PRIVATE_KEY') }}`.
        """;

    public static final String API_DOMAIN_TITLE = "API domain";
    public static final String API_DOMAIN = """
        Domain of the Nebius API as `host[:port]`. Each service is reached at `{service}.{apiDomain}`,
        e.g. `compute.api.nebius.cloud:443`. Defaults to `api.nebius.cloud:443`; only `nebius.cloud` domains are accepted.
        """;

    private ConnectionDocs() {
    }
}
