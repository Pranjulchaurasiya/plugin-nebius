package io.kestra.plugin.nebius.volumes;

import ai.nebius.pub.common.v1.ResourceMetadata;
import ai.nebius.pub.compute.v1.CreateDiskRequest;
import ai.nebius.pub.compute.v1.CreateFilesystemRequest;
import ai.nebius.pub.compute.v1.DiskSpec;
import ai.nebius.pub.compute.v1.FilesystemSpec;
import ai.nebius.pub.compute.v1.SourceImageFamily;
import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.nebius.AbstractNebiusTask;
import io.kestra.plugin.nebius.models.DiskType;
import io.kestra.plugin.nebius.models.FilesystemType;
import io.kestra.plugin.nebius.models.VolumeInfo;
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
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@SuperBuilder
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Getter
@NoArgsConstructor
@Schema(
    title = "Create a Nebius disk or shared filesystem",
    description = """
        Creates a Nebius AI Cloud block disk (`kind: DISK`) or shared filesystem (`kind: FILESYSTEM`) and waits until the
        create operation finishes.
        """
)
@Plugin(
    examples = {
        @Example(
            title = "Create a 1 TiB shared filesystem for training data",
            full = true,
            code = """
                id: nebius_filesystem
                namespace: company.team

                tasks:
                  - id: create_fs
                    type: io.kestra.plugin.nebius.volumes.Create
                    serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
                    publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
                    privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
                    projectId: project-e00example
                    kind: FILESYSTEM
                    name: training-data
                    sizeGibibytes: 1024
                    filesystemType: NETWORK_SSD
                """
        ),
        @Example(
            title = "Create a 200 GiB SSD disk",
            full = true,
            code = """
                id: nebius_disk
                namespace: company.team

                tasks:
                  - id: create_disk
                    type: io.kestra.plugin.nebius.volumes.Create
                    serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
                    publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
                    privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
                    projectId: project-e00example
                    kind: DISK
                    name: scratch-disk
                    sizeGibibytes: 200
                """
        )
    }
)
public class Create extends AbstractNebiusTask implements RunnableTask<Create.Output> {
    @NotNull
    @PluginProperty(group = "main")
    @Schema(title = "Project ID", description = "ID of the Nebius project (parent), e.g. `project-e00...`.")
    private Property<String> projectId;

    @NotNull
    @PluginProperty(group = "main")
    @Schema(title = "Name", description = "Name of the disk or filesystem, unique within the project.")
    private Property<String> name;

    @Builder.Default
    @PluginProperty(group = "main")
    @Schema(title = "Kind", description = "`DISK` for a block disk or `FILESYSTEM` for a shared filesystem. Defaults to `DISK`.")
    private Property<VolumeKind> kind = Property.ofValue(VolumeKind.DISK);

    @NotNull
    @PluginProperty(group = "main")
    @Schema(title = "Size in GiB")
    private Property<Long> sizeGibibytes;

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Disk type", description = "Type of the disk when `kind` is `DISK`. Defaults to `NETWORK_SSD`.")
    private Property<DiskType> diskType = Property.ofValue(DiskType.NETWORK_SSD);

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Filesystem type", description = "Type of the filesystem when `kind` is `FILESYSTEM`. Defaults to `NETWORK_SSD`.")
    private Property<FilesystemType> filesystemType = Property.ofValue(FilesystemType.NETWORK_SSD);

    @PluginProperty(group = "advanced")
    @Schema(title = "Source image family", description = "Optional image family to create the disk from, e.g. `ubuntu24.04-cuda12`. Disks only.")
    private Property<String> sourceImageFamily;

    @PluginProperty(group = "advanced")
    @Schema(title = "Labels", description = "Labels to set on the disk or filesystem.")
    private Property<Map<String, String>> labels;

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Wait timeout", description = "Maximum time to wait for the create operation. Defaults to `PT10M`.")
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
        var rKind = runContext.render(this.kind).as(VolumeKind.class).orElse(VolumeKind.DISK);
        var rSize = runContext.render(this.sizeGibibytes).as(Long.class)
            .orElseThrow(() -> new IllegalArgumentException("sizeGibibytes is required"));
        if (rSize <= 0) {
            throw new IllegalArgumentException("sizeGibibytes must be positive, got " + rSize);
        }
        if (rKind == VolumeKind.FILESYSTEM
            && runContext.render(this.sourceImageFamily).as(String.class).filter(v -> !v.isBlank()).isPresent()) {
            throw new IllegalArgumentException("sourceImageFamily applies to disks only; remove it or use kind: DISK");
        }
        var metadata = ResourceMetadata.newBuilder()
            .setParentId(renderRequired(runContext, this.projectId, "projectId"))
            .setName(renderRequired(runContext, this.name, "name"))
            .putAllLabels(runContext.render(this.labels).asMap(String.class, String.class))
            .build();
        var rTimeout = runContext.render(this.waitTimeout).as(Duration.class).orElse(Duration.ofMinutes(10));
        var rPoll = atLeastMinPollInterval(runContext, runContext.render(this.pollInterval).as(Duration.class).orElse(Duration.ofSeconds(5)));

        try (var client = createClient(runContext)) {
            var operation = switch (rKind) {
                case DISK -> client.createDisk(CreateDiskRequest.newBuilder()
                    .setMetadata(metadata)
                    .setSpec(diskSpec(runContext, rSize))
                    .build());
                case FILESYSTEM -> client.createFilesystem(CreateFilesystemRequest.newBuilder()
                    .setMetadata(metadata)
                    .setSpec(FilesystemSpec.newBuilder()
                        .setSizeGibibytes(rSize)
                        .setType(runContext.render(this.filesystemType).as(FilesystemType.class).orElse(FilesystemType.NETWORK_SSD).toProto()))
                    .build());
            };
            runContext.logger().info("Creating Nebius {} {} (operation {})", rKind, operation.getResourceId(), operation.getId());
            operation = client.awaitOperation(operation, rTimeout, rPoll, killed::get);
            var id = operation.getResourceId();
            var volume = rKind == VolumeKind.DISK ? client.getDisk(id) : client.getFilesystem(id);
            return Output.builder().volume(volume).operationId(operation.getId()).build();
        }
    }

    private DiskSpec diskSpec(RunContext runContext, long sizeGibibytes) throws Exception {
        var spec = DiskSpec.newBuilder()
            .setSizeGibibytes(sizeGibibytes)
            .setType(runContext.render(this.diskType).as(DiskType.class).orElse(DiskType.NETWORK_SSD).toProto());
        runContext.render(this.sourceImageFamily).as(String.class).filter(v -> !v.isBlank())
            .ifPresent(family -> spec.setSourceImageFamily(SourceImageFamily.newBuilder().setImageFamily(family)));
        return spec.build();
    }

    @Override
    public void kill() {
        killed.set(true);
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "The created disk or filesystem")
        private final VolumeInfo volume;

        @Schema(title = "ID of the create operation")
        private final String operationId;
    }
}
