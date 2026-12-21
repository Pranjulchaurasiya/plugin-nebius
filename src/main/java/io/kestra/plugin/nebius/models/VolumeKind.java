package io.kestra.plugin.nebius.models;

/** Which Nebius storage resource a volumes task targets. */
public enum VolumeKind {
    /** A block disk (`nebius.compute.v1.DiskService`). */
    DISK,
    /** A shared filesystem (`nebius.compute.v1.FilesystemService`). */
    FILESYSTEM
}
