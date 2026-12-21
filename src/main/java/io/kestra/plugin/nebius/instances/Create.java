package io.kestra.plugin.nebius.instances;

import ai.nebius.pub.common.v1.ResourceMetadata;
import ai.nebius.pub.compute.v1.AttachedDiskSpec;
import ai.nebius.pub.compute.v1.CreateInstanceRequest;
import ai.nebius.pub.compute.v1.DiskSpec;
import ai.nebius.pub.compute.v1.ExistingDisk;
import ai.nebius.pub.compute.v1.IPAddress;
import ai.nebius.pub.compute.v1.InstanceSpec;
import ai.nebius.pub.compute.v1.ManagedDisk;
import ai.nebius.pub.compute.v1.NetworkInterfaceSpec;
import ai.nebius.pub.compute.v1.PublicIPAddress;
import ai.nebius.pub.compute.v1.ResourcesSpec;
import ai.nebius.pub.compute.v1.SourceImageFamily;
import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.nebius.AbstractNebiusTask;
import io.kestra.plugin.nebius.NebiusApiException;
import io.kestra.plugin.nebius.NebiusClient;
import io.kestra.plugin.nebius.models.DiskType;
import io.kestra.plugin.nebius.models.InstanceInfo;
import io.kestra.plugin.nebius.models.InstanceState;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;
import org.slf4j.Logger;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@SuperBuilder
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Getter
@NoArgsConstructor
@Schema(
    title = "Create a Nebius GPU instance",
    description = """
        Creates a Nebius AI Cloud compute instance with a boot disk and one network interface, waits for the create
        operation to finish and, when `waitForStatus` is set, until the instance reaches that state.
        If waiting fails (operation error, timeout, `ERROR` state) or the execution is killed, the instance is deleted
        so it does not keep billing.
        """
)
@Plugin(
    examples = {
        @Example(
            title = "Create a GPU VM, wait until it is running, and always delete it",
            full = true,
            code = """
                id: nebius_job
                namespace: company.team

                tasks:
                  - id: create_vm
                    type: io.kestra.plugin.nebius.instances.Create
                    serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
                    publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
                    privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
                    projectId: project-e00example
                    name: train-{{ execution.id | lower }}
                    platform: gpu-h100-sxm
                    preset: 1gpu-16vcpu-200gb
                    subnetId: vpcsubnet-e00example
                    bootDiskImageFamily: ubuntu24.04-cuda12
                    waitForStatus: RUNNING

                  - id: log_ip
                    type: io.kestra.plugin.core.log.Log
                    message: "VM {{ outputs.create_vm.instanceId }} at {{ outputs.create_vm.ip }}"

                finally:
                  # create_vm deletes the instance itself if it fails; this deletes it once the job is done
                  - id: delete_vm
                    type: io.kestra.plugin.nebius.instances.Delete
                    runIf: "{{ outputs.create_vm.instanceId ?? false }}"
                    serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
                    publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
                    privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
                    instanceId: "{{ outputs.create_vm.instanceId }}"
                """
        )
    }
)
public class Create extends AbstractNebiusTask implements RunnableTask<Create.Output> {
    static final String NETWORK_INTERFACE_NAME = "eth0";

    @NotNull
    @PluginProperty(group = "main")
    @Schema(title = "Project ID", description = "ID of the Nebius project (parent) to create the instance in, e.g. `project-e00...`.")
    private Property<String> projectId;

    @NotNull
    @PluginProperty(group = "main")
    @Schema(title = "Instance name", description = "Name of the instance, unique within the project.")
    private Property<String> name;

    @NotNull
    @PluginProperty(group = "main")
    @Schema(title = "Platform", description = "Compute platform, e.g. `gpu-h100-sxm`. List them with `io.kestra.plugin.nebius.gpu.List`.")
    private Property<String> platform;

    @NotNull
    @PluginProperty(group = "main")
    @Schema(title = "Preset", description = "Resource preset of the platform, e.g. `1gpu-16vcpu-200gb`.")
    private Property<String> preset;

    @NotNull
    @PluginProperty(group = "main")
    @Schema(title = "Subnet ID", description = "ID of the VPC subnet for the network interface, e.g. `vpcsubnet-e00...`.")
    private Property<String> subnetId;

    @PluginProperty(group = "main")
    @Schema(
        title = "Boot disk image family",
        description = """
            Image family for a new boot disk, e.g. `ubuntu24.04-cuda12`. The disk is created with the instance.
            Set either `bootDiskImageFamily` or `bootDiskId`.
            """
    )
    private Property<String> bootDiskImageFamily;

    @PluginProperty(group = "advanced")
    @Schema(title = "Existing boot disk ID", description = "ID of an existing disk to boot from instead of creating one from `bootDiskImageFamily`.")
    private Property<String> bootDiskId;

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Boot disk size in GiB", description = "Size of the new boot disk. Defaults to 100.")
    private Property<Long> bootDiskSizeGibibytes = Property.ofValue(100L);

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Boot disk type", description = "Type of the new boot disk. Defaults to `NETWORK_SSD`.")
    private Property<DiskType> bootDiskType = Property.ofValue(DiskType.NETWORK_SSD);

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Public IP", description = "Whether to allocate a public IPv4 address. Defaults to `true`.")
    private Property<Boolean> publicIp = Property.ofValue(true);

    @PluginProperty(group = "advanced")
    @Schema(title = "cloud-init user data", description = "cloud-init configuration, for example to add SSH keys or install packages at boot.")
    private Property<String> cloudInitUserData;

    @PluginProperty(group = "advanced")
    @Schema(title = "Labels", description = "Labels to set on the instance.")
    private Property<Map<String, String>> labels;

    @PluginProperty(group = "advanced")
    @Schema(
        title = "Wait for status",
        description = "Instance state to wait for after the create operation finishes, e.g. `RUNNING`. When not set, the task returns once the operation finishes."
    )
    private Property<InstanceState> waitForStatus;

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Poll interval", description = "Interval between status checks. Defaults to `PT5S`; values below `PT1S` are raised to `PT1S`.")
    private Property<Duration> pollInterval = Property.ofValue(Duration.ofSeconds(5));

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Wait timeout", description = "Maximum time for the create operation and `waitForStatus` together. Defaults to `PT15M`.")
    private Property<Duration> waitTimeout = Property.ofValue(Duration.ofMinutes(15));

    @Getter(AccessLevel.NONE)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private final AtomicBoolean killed = new AtomicBoolean(false);

    @Override
    public Output run(RunContext runContext) throws Exception {
        var request = buildRequest(runContext);
        var rWaitForStatus = runContext.render(this.waitForStatus).as(InstanceState.class).orElse(null);
        var rPoll = atLeastMinPollInterval(runContext, runContext.render(this.pollInterval).as(Duration.class).orElse(Duration.ofSeconds(5)));
        var rTimeout = runContext.render(this.waitTimeout).as(Duration.class).orElse(Duration.ofMinutes(15));
        var logger = runContext.logger();
        var deadline = Instant.now().plus(rTimeout);

        try (var client = createClient(runContext)) {
            var operation = client.createInstance(request);
            var instanceId = operation.getResourceId();
            logger.info("Creating Nebius instance {} (operation {})", instanceId, operation.getId());
            try {
                operation = client.awaitOperation(operation, rTimeout, rPoll, killed::get);
                if (instanceId.isEmpty()) {
                    instanceId = operation.getResourceId();
                }
                var instance = rWaitForStatus != null
                    ? waitForStatus(client, instanceId, rWaitForStatus, rPoll, deadline)
                    : client.getInstance(instanceId);
                logger.info("Nebius instance {} is {}", instanceId, instance.getStatus());
                return Output.builder()
                    .instanceId(instance.getId())
                    .name(instance.getName())
                    .status(instance.getStatus())
                    .ip(instance.getIp())
                    .privateIp(instance.getPrivateIp())
                    .operationId(operation.getId())
                    .build();
            } catch (Exception e) {
                var interrupted = Thread.interrupted();
                var deleted = deleteQuietly(client, instanceId, logger);
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
                throw new IllegalStateException("Failed while creating Nebius instance " + instanceId + "; "
                    + (deleted ? "it was deleted or never created" : "deletion failed, delete it manually") + ": " + e.getMessage(), e);
            }
        }
    }

    CreateInstanceRequest buildRequest(RunContext runContext) throws Exception {
        var rBootDiskId = runContext.render(this.bootDiskId).as(String.class).filter(v -> !v.isBlank()).orElse(null);
        var rImageFamily = runContext.render(this.bootDiskImageFamily).as(String.class).filter(v -> !v.isBlank()).orElse(null);
        if ((rBootDiskId == null) == (rImageFamily == null)) {
            throw new IllegalArgumentException("Set exactly one of bootDiskImageFamily or bootDiskId");
        }
        var rName = renderRequired(runContext, this.name, "name");

        var bootDisk = AttachedDiskSpec.newBuilder().setAttachMode(AttachedDiskSpec.AttachMode.READ_WRITE);
        if (rBootDiskId != null) {
            bootDisk.setExistingDisk(ExistingDisk.newBuilder().setId(rBootDiskId));
        } else {
            var rSize = runContext.render(this.bootDiskSizeGibibytes).as(Long.class).orElse(100L);
            if (rSize <= 0) {
                throw new IllegalArgumentException("bootDiskSizeGibibytes must be positive, got " + rSize);
            }
            var rType = runContext.render(this.bootDiskType).as(DiskType.class).orElse(DiskType.NETWORK_SSD);
            bootDisk.setManagedDisk(ManagedDisk.newBuilder()
                .setName(rName + "-boot")
                .setSpec(DiskSpec.newBuilder()
                    .setSizeGibibytes(rSize)
                    .setType(rType.toProto())
                    .setSourceImageFamily(SourceImageFamily.newBuilder().setImageFamily(rImageFamily))));
        }

        var nic = NetworkInterfaceSpec.newBuilder()
            .setName(NETWORK_INTERFACE_NAME)
            .setSubnetId(renderRequired(runContext, this.subnetId, "subnetId"))
            .setIpAddress(IPAddress.getDefaultInstance());
        if (runContext.render(this.publicIp).as(Boolean.class).orElse(true)) {
            nic.setPublicIpAddress(PublicIPAddress.getDefaultInstance());
        }

        var spec = InstanceSpec.newBuilder()
            .setResources(ResourcesSpec.newBuilder()
                .setPlatform(renderRequired(runContext, this.platform, "platform"))
                .setPreset(renderRequired(runContext, this.preset, "preset")))
            .setBootDisk(bootDisk)
            .addNetworkInterfaces(nic);
        runContext.render(this.cloudInitUserData).as(String.class).filter(v -> !v.isBlank()).ifPresent(spec::setCloudInitUserData);

        var metadata = ResourceMetadata.newBuilder()
            .setParentId(renderRequired(runContext, this.projectId, "projectId"))
            .setName(rName)
            .putAllLabels(runContext.render(this.labels).asMap(String.class, String.class));

        return CreateInstanceRequest.newBuilder().setMetadata(metadata).setSpec(spec).build();
    }

    private InstanceInfo waitForStatus(NebiusClient client, String instanceId, InstanceState target, Duration interval, Instant deadline)
        throws InterruptedException {
        var instance = client.getInstance(instanceId);
        while (!target.name().equals(instance.getStatus())) {
            if (killed.get()) {
                throw new IllegalStateException("Task was killed while waiting for instance " + instanceId);
            }
            if (InstanceState.ERROR.name().equals(instance.getStatus())) {
                throw new IllegalStateException("Instance " + instanceId + " entered ERROR state while waiting for " + target);
            }
            var remaining = Duration.between(Instant.now(), deadline);
            if (remaining.isNegative() || remaining.isZero()) {
                throw new IllegalStateException("Timed out waiting for instance " + instanceId + " to reach " + target
                    + " (last state " + instance.getStatus() + ")");
            }
            Thread.sleep(Math.min(interval.toMillis(), remaining.toMillis()));
            instance = client.getInstance(instanceId);
        }
        return instance;
    }

    private static boolean deleteQuietly(NebiusClient client, String instanceId, Logger logger) {
        if (instanceId == null || instanceId.isEmpty()) {
            return false;
        }
        try {
            client.deleteInstance(instanceId);
            logger.warn("Requested deletion of Nebius instance {} after a failed or killed create", instanceId);
            return true;
        } catch (NebiusApiException e) {
            if (e.isNotFound()) {
                logger.info("Nebius instance {} does not exist, nothing to clean up", instanceId);
                return true;
            }
            logger.error("Could not delete Nebius instance {}; delete it manually: {}", instanceId, e.getMessage(), e);
            return false;
        } catch (Exception e) {
            logger.error("Could not delete Nebius instance {}; delete it manually: {}", instanceId, e.getMessage(), e);
            return false;
        }
    }

    @Override
    public void kill() {
        killed.set(true);
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "Instance ID")
        private final String instanceId;

        @Schema(title = "Instance name")
        private final String name;

        @Schema(title = "Instance state when the task completed")
        private final String status;

        @Schema(title = "Public IPv4 address, if one was allocated")
        private final String ip;

        @Schema(title = "Private IPv4 address")
        private final String privateIp;

        @Schema(title = "ID of the create operation")
        private final String operationId;
    }
}
