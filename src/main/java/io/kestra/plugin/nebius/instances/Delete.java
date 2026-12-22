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
    title = "Delete a Nebius instance",
    description = """
        Deletes a Nebius AI Cloud compute instance and, by default, waits until the delete operation finishes.
        """
)
@Plugin(
    examples = {
        @Example(
            title = "Delete an instance",
            full = true,
            code = """
                id: nebius_delete
                namespace: company.team

                inputs:
                  - id: instance_id
                    type: STRING

                tasks:
                  - id: delete
                    type: io.kestra.plugin.nebius.instances.Delete
                    serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
                    publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
                    privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
                    instanceId: "{{ inputs.instance_id }}"
                """
        )
    }
)
public class Delete extends AbstractInstanceAction {
    @Override
    protected Operation start(NebiusClient client, String instanceId) {
        return client.deleteInstance(instanceId);
    }

    @Override
    protected String verb() {
        return "deletion";
    }
}
