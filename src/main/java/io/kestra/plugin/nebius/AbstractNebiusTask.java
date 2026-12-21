package io.kestra.plugin.nebius;

import io.kestra.core.exceptions.IllegalVariableEvaluationException;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.Task;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.nebius.auth.ServiceAccountJwt;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.time.Duration;

/**
 * Base task holding the Nebius service account credentials. The authorized key signs a short-lived JWT that is
 * exchanged for an IAM access token, refreshed automatically before it expires.
 */
@SuperBuilder
@ToString
@EqualsAndHashCode
@Getter
@NoArgsConstructor
public abstract class AbstractNebiusTask extends Task {
    public static final Duration MIN_POLL_INTERVAL = Duration.ofSeconds(1);

    @NotNull
    @PluginProperty(group = "connection")
    @Schema(
        title = "Service account ID",
        description = """
            ID of the Nebius service account the authorized key belongs to, e.g. `serviceaccount-e00...`.
            """
    )
    private Property<String> serviceAccountId;

    @NotNull
    @PluginProperty(group = "connection")
    @Schema(
        title = "Public key ID",
        description = """
            ID of the service account's authorized key (public key), e.g. `publickey-e00...`. Sent as the JWT `kid` header.
            """
    )
    private Property<String> publicKeyId;

    @NotNull
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    @PluginProperty(group = "connection", secret = true)
    @Schema(
        title = "Private key",
        description = """
            PEM-encoded RSA private key of the authorized key (`BEGIN PRIVATE KEY` or `BEGIN RSA PRIVATE KEY`).
            Store it as a secret and reference it with `{{ secret('NEBIUS_PRIVATE_KEY') }}`.
            """
    )
    private Property<String> privateKey;

    @Builder.Default
    @PluginProperty(group = "connection")
    @Schema(
        title = "API domain",
        description = """
            Domain of the Nebius API as `host[:port]`. Each service is reached at `{service}.{apiDomain}`,
            e.g. `compute.api.nebius.cloud:443`. Defaults to `api.nebius.cloud:443`; only `nebius.cloud` domains are accepted.
            """
    )
    private Property<String> apiDomain = Property.ofValue(NebiusClient.DEFAULT_API_DOMAIN);

    protected NebiusClient createClient(RunContext runContext) throws IllegalVariableEvaluationException {
        return createClient(runContext, serviceAccountId, publicKeyId, privateKey, apiDomain);
    }

    public static NebiusClient createClient(
        RunContext runContext,
        Property<String> serviceAccountId,
        Property<String> publicKeyId,
        Property<String> privateKey,
        Property<String> apiDomain
    ) throws IllegalVariableEvaluationException {
        var jwt = new ServiceAccountJwt(
            renderRequired(runContext, serviceAccountId, "serviceAccountId"),
            renderRequired(runContext, publicKeyId, "publicKeyId"),
            renderRequired(runContext, privateKey, "privateKey")
        );
        var rApiDomain = runContext.render(apiDomain).as(String.class).orElse(NebiusClient.DEFAULT_API_DOMAIN);
        var allowCustom = runContext.<Object>pluginConfiguration(NebiusClient.ALLOW_CUSTOM_API_DOMAIN_CONFIG)
            .map(value -> Boolean.parseBoolean(value.toString()))
            .orElse(false);
        if (allowCustom) {
            runContext.logger().warn("allowCustomApiDomain is enabled: the Nebius key and token are sent to {}. Use it for tests only.", rApiDomain);
        }
        return new NebiusClient(rApiDomain, allowCustom, jwt);
    }

    public static String renderRequired(RunContext runContext, Property<String> property, String name)
        throws IllegalVariableEvaluationException {
        return runContext.render(property).as(String.class)
            .map(String::trim)
            .filter(value -> !value.isEmpty())
            .orElseThrow(() -> new IllegalArgumentException(name + " is required and rendered to an empty value"));
    }

    public static Duration atLeastMinPollInterval(RunContext runContext, Duration interval) {
        if (interval.compareTo(MIN_POLL_INTERVAL) < 0) {
            runContext.logger().warn("pollInterval {} is below the {} minimum, using {}", interval, MIN_POLL_INTERVAL, MIN_POLL_INTERVAL);
            return MIN_POLL_INTERVAL;
        }
        return interval;
    }
}
