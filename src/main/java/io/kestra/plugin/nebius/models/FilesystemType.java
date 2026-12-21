package io.kestra.plugin.nebius.models;

import ai.nebius.pub.compute.v1.FilesystemSpec;

/** Nebius shared filesystem types (`nebius.compute.v1.FilesystemSpec.FilesystemType`). */
public enum FilesystemType {
    NETWORK_SSD,
    NETWORK_HDD,
    WEKA,
    VAST;

    public FilesystemSpec.FilesystemType toProto() {
        return FilesystemSpec.FilesystemType.valueOf(name());
    }
}
