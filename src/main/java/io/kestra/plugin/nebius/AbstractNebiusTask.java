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

@SuperBuilder
@ToString
@EqualsAndHashCode
@Getter
@NoArgsConstructor
public abstract class AbstractNebiusTask extends Task {
    @NotNull
    @PluginProperty(group = "connection")
    @Schema(title = ConnectionDocs.SERVICE_ACCOUNT_ID_TITLE, description = ConnectionDocs.SERVICE_ACCOUNT_ID)
    private Property<String> serviceAccountId;

    @NotNull
    @PluginProperty(group = "connection")
    @Schema(title = ConnectionDocs.PUBLIC_KEY_ID_TITLE, description = ConnectionDocs.PUBLIC_KEY_ID)
    private Property<String> publicKeyId;

    @NotNull
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    @PluginProperty(group = "connection", secret = true)
    @Schema(title = ConnectionDocs.PRIVATE_KEY_TITLE, description = ConnectionDocs.PRIVATE_KEY)
    private Property<String> privateKey;

    @Builder.Default
    @PluginProperty(group = "connection")
    @Schema(title = ConnectionDocs.API_DOMAIN_TITLE, description = ConnectionDocs.API_DOMAIN)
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
}
