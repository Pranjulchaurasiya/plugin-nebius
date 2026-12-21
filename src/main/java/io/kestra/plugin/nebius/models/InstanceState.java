package io.kestra.plugin.nebius.models;

/** Nebius instance states (`nebius.compute.v1.InstanceStatus.InstanceState`). */
public enum InstanceState {
    CREATING,
    UPDATING,
    STARTING,
    RUNNING,
    STOPPING,
    STOPPED,
    DELETING,
    ERROR
}
