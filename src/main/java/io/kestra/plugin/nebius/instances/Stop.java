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
    title = "Stop a running Nebius instance",
    description = """
        Stops a Nebius AI Cloud compute instance and, by default, waits until the stop operation finishes. Disks are kept.
        """
)
@Plugin(
    examples = {
        @Example(
            title = "Stop an instance at the end of the working day",
            full = true,
            code = """
                id: nebius_stop
                namespace: company.team

                tasks:
                  - id: stop
                    type: io.kestra.plugin.nebius.instances.Stop
                    serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
                    publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
                    privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
                    instanceId: computeinstance-e00example

                triggers:
                  - id: evening
                    type: io.kestra.plugin.core.trigger.Schedule
                    cron: "0 19 * * 1-5"
                """
        )
    }
)
public class Stop extends AbstractInstanceAction {
    @Override
    protected Operation start(NebiusClient client, String instanceId) {
        return client.stopInstance(instanceId);
    }

    @Override
    protected String verb() {
        return "stop";
    }
}
