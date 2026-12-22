package io.kestra.plugin.nebius.instances;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.nebius.AbstractNebiusTask;
import io.kestra.plugin.nebius.models.InstanceInfo;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;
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
@Schema(
    title = "Get a Nebius instance",
    description = """
        Fetches a Nebius AI Cloud compute instance by ID, with its state and IP addresses.
        """
)
@Plugin(
    examples = {
        @Example(
            title = "Log the state and public IP of an instance",
            full = true,
            code = """
                id: nebius_get
                namespace: company.team

                tasks:
                  - id: get
                    type: io.kestra.plugin.nebius.instances.Get
                    serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
                    publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
                    privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
                    instanceId: computeinstance-e00example

                  - id: log
                    type: io.kestra.plugin.core.log.Log
                    message: "{{ outputs.get.instance.status }} at {{ outputs.get.instance.ip }}"
                """
        )
    }
)
public class Get extends AbstractNebiusTask implements RunnableTask<Get.Output> {
    @NotNull
    @PluginProperty(group = "main")
    @Schema(
        title = "Instance ID",
        description = """
            ID of the instance, e.g. `computeinstance-e00...`.
            """
    )
    private Property<String> instanceId;

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rInstanceId = renderRequired(runContext, this.instanceId, "instanceId");
        try (var client = createClient(runContext)) {
            return Output.builder().instance(client.getInstance(rInstanceId)).build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "The instance")
        private final InstanceInfo instance;
    }
}
