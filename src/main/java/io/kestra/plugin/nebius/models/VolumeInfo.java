package io.kestra.plugin.nebius.models;

import ai.nebius.pub.compute.v1.Disk;
import ai.nebius.pub.compute.v1.Filesystem;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;

/** A Nebius disk or shared filesystem, as returned in task outputs. */
@Builder
@Getter
public class VolumeInfo {
    @Schema(title = "Volume ID")
    private final String id;

    @Schema(title = "Volume name")
    private final String name;

    @Schema(title = "Project ID (parent) of the volume")
    private final String projectId;

    @Schema(
        title = "Kind of volume",
        description = """
            `DISK` or `FILESYSTEM`.
            """
    )
    private final VolumeKind kind;

    @Schema(title = "Storage type, e.g. `NETWORK_SSD`")
    private final String type;

    @Schema(title = "Volume state, e.g. `READY`")
    private final String status;

    @Schema(title = "Size in bytes")
    private final Long sizeBytes;

    @Schema(title = "Creation time")
    private final Instant createdAt;

    public static VolumeInfo of(Disk disk) {
        var metadata = disk.getMetadata();
        return VolumeInfo.builder()
            .id(metadata.getId())
            .name(metadata.getName())
            .projectId(metadata.getParentId())
            .kind(VolumeKind.DISK)
            .type(disk.getSpec().getType().name())
            .status(disk.getStatus().getState().name())
            .sizeBytes(disk.getStatus().getSizeBytes())
            .createdAt(Timestamps.toInstant(metadata.hasCreatedAt(), metadata.getCreatedAt()))
            .build();
    }

    public static VolumeInfo of(Filesystem filesystem) {
        var metadata = filesystem.getMetadata();
        return VolumeInfo.builder()
            .id(metadata.getId())
            .name(metadata.getName())
            .projectId(metadata.getParentId())
            .kind(VolumeKind.FILESYSTEM)
            .type(filesystem.getSpec().getType().name())
            .status(filesystem.getStatus().getState().name())
            .sizeBytes(filesystem.getStatus().getSizeBytes())
            .createdAt(Timestamps.toInstant(metadata.hasCreatedAt(), metadata.getCreatedAt()))
            .build();
    }
}
