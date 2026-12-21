package io.kestra.plugin.nebius.models;

import ai.nebius.pub.compute.v1.DiskSpec;

/** Nebius disk types (`nebius.compute.v1.DiskSpec.DiskType`). */
public enum DiskType {
    NETWORK_SSD,
    NETWORK_HDD,
    NETWORK_SSD_NON_REPLICATED,
    NETWORK_SSD_IO_M3;

    public DiskSpec.DiskType toProto() {
        return DiskSpec.DiskType.valueOf(name());
    }
}
