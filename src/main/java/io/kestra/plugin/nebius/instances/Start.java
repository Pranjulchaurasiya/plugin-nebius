package io.kestra.plugin.nebius.instances;

import ai.nebius.pub.common.v1.Operation;
import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.plugin.nebius.NebiusClient;
import io.swagger.v3.oas.annotations.media.Schema;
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
    title = "Start a stopped Nebius instance",
    description = """
        Starts a stopped Nebius AI Cloud compute instance and, by default, waits until the start operation finishes.
        """
)
@Plugin(
    examples = {
        @Example(
            title = "Start an instance and wait for the operation",
            full = true,
            code = """
                id: nebius_start
                namespace: company.team

                inputs:
                  - id: instance_id
                    type: STRING

                tasks:
                  - id: start
                    type: io.kestra.plugin.nebius.instances.Start
                    serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
                    publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
                    privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
                    instanceId: "{{ inputs.instance_id }}"
                """
        )
    }
)
public class Start extends AbstractInstanceAction {
    @Override
    protected Operation start(NebiusClient client, String instanceId) {
        return client.startInstance(instanceId);
    }

    @Override
    protected String verb() {
        return "start";
    }
}
