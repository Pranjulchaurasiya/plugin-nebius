package io.kestra.plugin.nebius.instances;

import ai.nebius.pub.common.v1.Operation;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.nebius.AbstractNebiusAction;
import io.kestra.plugin.nebius.NebiusClient;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

@SuperBuilder
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Getter
@NoArgsConstructor
public abstract class AbstractInstanceAction extends AbstractNebiusAction {
    @NotNull
    @PluginProperty(group = "main")
    @Schema(
        title = "Instance ID",
        description = """
            ID of the instance, e.g. `computeinstance-e00...`.
            """
    )
    private Property<String> instanceId;

    protected abstract Operation start(NebiusClient client, String instanceId);

    protected abstract String verb();

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rId = renderRequired(runContext, this.instanceId, "instanceId");
        return execute(runContext, verb(), "instance " + rId, client -> start(client, rId));
    }
}
