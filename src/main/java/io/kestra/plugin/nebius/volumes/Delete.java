package io.kestra.plugin.nebius.volumes;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.nebius.AbstractNebiusAction;
import io.kestra.plugin.nebius.models.VolumeKind;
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
    title = "Delete a Nebius disk or shared filesystem",
    description = """
        Deletes a Nebius AI Cloud block disk or shared filesystem and, by default, waits until the delete operation finishes.
        """
)
@Plugin(
    examples = {
        @Example(
            title = "Delete a shared filesystem",
            full = true,
            code = """
                id: nebius_delete_filesystem
                namespace: company.team

                inputs:
                  - id: filesystem_id
                    type: STRING

                tasks:
                  - id: delete_fs
                    type: io.kestra.plugin.nebius.volumes.Delete
                    serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
                    publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
                    privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
                    kind: FILESYSTEM
                    volumeId: "{{ inputs.filesystem_id }}"
                """
        )
    }
)
public class Delete extends AbstractNebiusAction {
    @NotNull
    @PluginProperty(group = "main")
    @Schema(
        title = "Volume ID",
        description = """
            ID of the disk or filesystem to delete.
            """
    )
    private Property<String> volumeId;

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
        var rId = renderRequired(runContext, this.volumeId, "volumeId");
        var rKind = runContext.render(this.kind).as(VolumeKind.class).orElse(VolumeKind.DISK);
        return execute(runContext, "deletion", rKind + " " + rId,
            client -> rKind == VolumeKind.DISK ? client.deleteDisk(rId) : client.deleteFilesystem(rId));
    }
}
