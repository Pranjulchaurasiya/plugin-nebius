package io.kestra.plugin.nebius.volumes;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.nebius.AbstractNebiusList;
import io.kestra.plugin.nebius.models.VolumeInfo;
import io.kestra.plugin.nebius.models.VolumeKind;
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
    title = "List Nebius disks or shared filesystems",
    description = """
        Lists the block disks (`kind: DISK`) or shared filesystems (`kind: FILESYSTEM`) of a Nebius project.
        """
)
@Plugin(
    examples = {
        @Example(
            title = "List the shared filesystems of a project",
            full = true,
            code = """
                id: nebius_list_filesystems
                namespace: company.team

                tasks:
                  - id: list_fs
                    type: io.kestra.plugin.nebius.volumes.List
                    serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
                    publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
                    privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
                    projectId: project-e00example
                    kind: FILESYSTEM
                """
        )
    }
)
public class List extends AbstractNebiusList implements RunnableTask<List.Output> {
    @Builder.Default
    @PluginProperty(group = "main")
    @Schema(
        title = "Kind",
        description = """
            `DISK` or `FILESYSTEM`. Defaults to `DISK`.
            """
    )
    private Property<VolumeKind> kind = Property.ofValue(VolumeKind.DISK);

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rProjectId = renderRequired(runContext, this.getProjectId(), "projectId");
        var rKind = runContext.render(this.kind).as(VolumeKind.class).orElse(VolumeKind.DISK);
        try (var client = createClient(runContext)) {
            var volumes = rKind == VolumeKind.DISK ? client.listDisks(rProjectId) : client.listFilesystems(rProjectId);
            runContext.logger().info("Found {} Nebius {}(s) in project {}", volumes.size(), rKind, rProjectId);
            var fetched = fetch(runContext, volumes);
            return Output.builder().volumes(fetched.items()).volume(fetched.first()).uri(fetched.uri()).size(fetched.size()).build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(
            title = "Disks or filesystems in the project",
            description = """
                Set when `fetchType` is `FETCH`.
                """
        )
        private final java.util.List<VolumeInfo> volumes;

        @Schema(
            title = "First volume found, if any",
            description = """
                Set when `fetchType` is `FETCH_ONE`.
                """
        )
        private final VolumeInfo volume;

        @Schema(
            title = "URI of the stored items",
            description = """
                Set when `fetchType` is `STORE`.
                """
        )
        private final URI uri;

        @Schema(title = "Number of disks or filesystems found, whatever the `fetchType`")
        private final Integer size;
    }
}
