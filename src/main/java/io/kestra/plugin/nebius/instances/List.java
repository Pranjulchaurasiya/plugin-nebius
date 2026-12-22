package io.kestra.plugin.nebius.instances;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.nebius.AbstractNebiusList;
import io.kestra.plugin.nebius.models.InstanceInfo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.net.URI;

@SuperBuilder
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Getter
@NoArgsConstructor
@Schema(
    title = "List Nebius instances in a project",
    description = """
        Lists all Nebius AI Cloud compute instances in a project, following pagination.
        """
)
@Plugin(
    examples = {
        @Example(
            title = "List instances in a project",
            full = true,
            code = """
                id: nebius_list
                namespace: company.team

                tasks:
                  - id: list_vms
                    type: io.kestra.plugin.nebius.instances.List
                    serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
                    publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
                    privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
                    projectId: project-e00example

                  - id: log_results
                    type: io.kestra.plugin.core.log.Log
                    message: "Found {{ outputs.list_vms.size }} instances"
                """
        )
    }
)
public class List extends AbstractNebiusList implements RunnableTask<List.Output> {
    @Override
    public Output run(RunContext runContext) throws Exception {
        var rProjectId = renderRequired(runContext, this.getProjectId(), "projectId");
        try (var client = createClient(runContext)) {
            var instances = client.listInstances(rProjectId);
            runContext.logger().info("Found {} Nebius instance(s) in project {}", instances.size(), rProjectId);
            var fetched = fetch(runContext, instances);
            return Output.builder().instances(fetched.items()).instance(fetched.first()).uri(fetched.uri()).size(fetched.size()).build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(
            title = "Instances in the project",
            description = """
                Set when `fetchType` is `FETCH`.
                """
        )
        private final java.util.List<InstanceInfo> instances;

        @Schema(
            title = "First instance found, if any",
            description = """
                Set when `fetchType` is `FETCH_ONE`.
                """
        )
        private final InstanceInfo instance;

        @Schema(
            title = "URI of the stored items",
            description = """
                Set when `fetchType` is `STORE`.
                """
        )
        private final URI uri;

        @Schema(title = "Number of instances found, whatever the `fetchType`")
        private final Integer size;
    }
}
