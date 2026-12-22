package io.kestra.plugin.nebius.models;

import ai.nebius.pub.compute.v1.Instance;
import ai.nebius.pub.compute.v1.NetworkInterfaceStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.Map;

/** A Nebius compute instance, as returned in task outputs. */
@Builder
@Getter
public class InstanceInfo {
    @Schema(title = "Instance ID")
    private final String id;

    @Schema(title = "Instance name")
    private final String name;

    @Schema(title = "Project ID (parent) of the instance")
    private final String projectId;

    @Schema(
        title = "Instance state",
        description = """
            One of `CREATING`, `UPDATING`, `STARTING`, `RUNNING`, `STOPPING`, `STOPPED`, `DELETING`, `ERROR`.
            """
    )
    private final String status;

    @Schema(title = "Compute platform, e.g. `gpu-h100-sxm`")
    private final String platform;

    @Schema(title = "Resource preset, e.g. `1gpu-16vcpu-200gb`")
    private final String preset;

    @Schema(title = "Public IPv4 address of the first network interface, if any")
    private final String ip;

    @Schema(title = "Private IPv4 address of the first network interface")
    private final String privateIp;

    @Schema(title = "Labels")
    private final Map<String, String> labels;

    @Schema(title = "Creation time")
    private final Instant createdAt;

    public static InstanceInfo of(Instance instance) {
        var metadata = instance.getMetadata();
        var spec = instance.getSpec();
        var status = instance.getStatus();
        NetworkInterfaceStatus nic = status.getNetworkInterfacesCount() > 0 ? status.getNetworkInterfaces(0) : null;
        return InstanceInfo.builder()
            .id(metadata.getId())
            .name(metadata.getName())
            .projectId(metadata.getParentId())
            .status(status.getState().name())
            .platform(spec.getResources().getPlatform())
            .preset(spec.getResources().getPreset())
            .ip(nic != null && nic.hasPublicIpAddress() ? stripPrefix(nic.getPublicIpAddress().getAddress()) : null)
            .privateIp(nic != null && nic.hasIpAddress() ? stripPrefix(nic.getIpAddress().getAddress()) : null)
            .labels(Map.copyOf(metadata.getLabelsMap()))
            .createdAt(Timestamps.toInstant(metadata.hasCreatedAt(), metadata.getCreatedAt()))
            .build();
    }

    // Addresses may come with a CIDR suffix (e.g. 203.0.113.10/32); outputs expose the bare address
    static String stripPrefix(String address) {
        if (address == null || address.isBlank()) {
            return null;
        }
        var slash = address.indexOf('/');
        return slash > 0 ? address.substring(0, slash) : address;
    }
}
