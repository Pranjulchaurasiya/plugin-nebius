package io.kestra.plugin.nebius.volumes;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.nebius.AbstractNebiusTask;
import io.kestra.plugin.nebius.models.VolumeKind;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

@SuperBuilder
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Getter
@NoArgsConstructor
@Schema(
    title = "Delete a Nebius disk or shared filesystem",
    description = "Deletes a Nebius AI Cloud block disk or shared filesystem and, by default, waits until the delete operation finishes."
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
public class Delete extends AbstractNebiusTask implements RunnableTask<Delete.Output> {
    @NotNull
    @PluginProperty(group = "main")
    @Schema(title = "Volume ID", description = "ID of the disk or filesystem to delete.")
    private Property<String> volumeId;

    @Builder.Default
    @PluginProperty(group = "main")
    @Schema(title = "Kind", description = "`DISK` or `FILESYSTEM`. Defaults to `DISK`.")
    private Property<VolumeKind> kind = Property.ofValue(VolumeKind.DISK);

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Wait for the operation", description = "When `true` (default), the task waits until the delete operation finishes and fails if it fails.")
    private Property<Boolean> wait = Property.ofValue(true);

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Wait timeout", description = "Maximum time to wait for the delete operation. Defaults to `PT10M`.")
    private Property<Duration> waitTimeout = Property.ofValue(Duration.ofMinutes(10));

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Poll interval", description = "Interval between operation status checks. Defaults to `PT5S`; values below `PT1S` are raised to `PT1S`.")
    private Property<Duration> pollInterval = Property.ofValue(Duration.ofSeconds(5));

    @Getter(AccessLevel.NONE)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private final AtomicBoolean killed = new AtomicBoolean(false);

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rId = renderRequired(runContext, this.volumeId, "volumeId");
        var rKind = runContext.render(this.kind).as(VolumeKind.class).orElse(VolumeKind.DISK);
        var rWait = runContext.render(this.wait).as(Boolean.class).orElse(true);
        var rTimeout = runContext.render(this.waitTimeout).as(Duration.class).orElse(Duration.ofMinutes(10));
        var rPoll = atLeastMinPollInterval(runContext, runContext.render(this.pollInterval).as(Duration.class).orElse(Duration.ofSeconds(5)));

        try (var client = createClient(runContext)) {
            var operation = rKind == VolumeKind.DISK ? client.deleteDisk(rId) : client.deleteFilesystem(rId);
            runContext.logger().info("Requested deletion of Nebius {} {} (operation {})", rKind, rId, operation.getId());
            if (rWait) {
                operation = client.awaitOperation(operation, rTimeout, rPoll, killed::get);
            }
            return Output.builder().volumeId(rId).operationId(operation.getId()).done(operation.hasFinishedAt()).build();
        }
    }

    @Override
    public void kill() {
        killed.set(true);
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "ID of the deleted disk or filesystem")
        private final String volumeId;

        @Schema(title = "ID of the delete operation")
        private final String operationId;

        @Schema(title = "Whether the operation had finished when the task completed")
        private final Boolean done;
    }
}
