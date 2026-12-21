package io.kestra.plugin.nebius.gpu;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.nebius.AbstractNebiusTask;
import io.kestra.plugin.nebius.models.PlatformInfo;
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
    title = "List Nebius GPU platforms and presets",
    description = """
        Lists the compute platforms available to a Nebius project with their resource presets (vCPUs, memory, GPUs).
        Use the platform and preset names in `io.kestra.plugin.nebius.instances.Create`.
        """
)
@Plugin(
    examples = {
        @Example(
            title = "List GPU platforms and log their names",
            full = true,
            code = """
                id: nebius_gpu_platforms
                namespace: company.team

                tasks:
                  - id: platforms
                    type: io.kestra.plugin.nebius.gpu.List
                    serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
                    publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
                    privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
                    projectId: project-e00example

                  - id: log
                    type: io.kestra.plugin.core.log.Log
                    message: "{{ outputs.platforms.platforms | jq('.[].name') }}"
                """
        )
    }
)
public class List extends AbstractNebiusTask implements RunnableTask<List.Output> {
    @NotNull
    @PluginProperty(group = "main")
    @Schema(title = "Project ID", description = "ID of the Nebius project (parent), e.g. `project-e00...`.")
    private Property<String> projectId;

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "GPU platforms only", description = "When `true` (default), platforms whose presets have no GPU are left out.")
    private Property<Boolean> gpuOnly = Property.ofValue(true);

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rProjectId = renderRequired(runContext, this.projectId, "projectId");
        var rGpuOnly = runContext.render(this.gpuOnly).as(Boolean.class).orElse(true);
        try (var client = createClient(runContext)) {
            var platforms = client.listPlatforms(rProjectId).stream()
                .filter(platform -> !rGpuOnly || platform.hasGpu())
                .toList();
            runContext.logger().info("Found {} Nebius platform(s) for project {}", platforms.size(), rProjectId);
            return Output.builder().platforms(platforms).size(platforms.size()).build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "Platforms with their presets")
        private final java.util.List<PlatformInfo> platforms;

        @Schema(title = "Number of platforms")
        private final Integer size;
    }
}
