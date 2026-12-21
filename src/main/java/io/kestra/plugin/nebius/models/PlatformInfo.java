package io.kestra.plugin.nebius.models;

import ai.nebius.pub.compute.v1.Platform;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.util.List;

/** A Nebius compute platform and its resource presets, as returned in task outputs. */
@Builder
@Getter
public class PlatformInfo {
    @Schema(title = "Platform name, e.g. `gpu-h100-sxm`")
    private final String name;

    @Schema(title = "Human-readable platform name")
    private final String humanReadableName;

    @Schema(title = "GPU memory per GPU in gigabytes, 0 for CPU-only platforms")
    private final Integer gpuMemoryGigabytes;

    @Schema(title = "Resource presets available on the platform")
    private final List<PresetInfo> presets;

    public boolean hasGpu() {
        return presets.stream().anyMatch(p -> p.getGpuCount() != null && p.getGpuCount() > 0);
    }

    public static PlatformInfo of(Platform platform) {
        var spec = platform.getSpec();
        return PlatformInfo.builder()
            .name(platform.getMetadata().getName())
            .humanReadableName(spec.getHumanReadableName())
            .gpuMemoryGigabytes(spec.getGpuMemoryGigabytes())
            .presets(spec.getPresetsList().stream()
                .map(preset -> PresetInfo.builder()
                    .name(preset.getName())
                    .vcpuCount(preset.getResources().getVcpuCount())
                    .memoryGibibytes(preset.getResources().getMemoryGibibytes())
                    .gpuCount(preset.getResources().getGpuCount())
                    .build())
                .toList())
            .build();
    }

    @Builder
    @Getter
    public static class PresetInfo {
        @Schema(title = "Preset name, e.g. `1gpu-16vcpu-200gb`")
        private final String name;

        @Schema(title = "Number of vCPUs")
        private final Integer vcpuCount;

        @Schema(title = "Memory in GiB")
        private final Integer memoryGibibytes;

        @Schema(title = "Number of GPUs")
        private final Integer gpuCount;
    }
}
