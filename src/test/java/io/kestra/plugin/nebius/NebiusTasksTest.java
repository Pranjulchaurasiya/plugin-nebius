package io.kestra.plugin.nebius;

import ai.nebius.pub.common.v1.ResourceMetadata;
import ai.nebius.pub.compute.v1.InstanceStatus.InstanceState;
import ai.nebius.pub.compute.v1.Platform;
import ai.nebius.pub.compute.v1.PlatformSpec;
import ai.nebius.pub.compute.v1.Preset;
import ai.nebius.pub.compute.v1.PresetResources;
import com.fasterxml.jackson.core.type.TypeReference;
import io.grpc.Status;
import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.Output;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.models.tasks.Task;
import io.kestra.core.models.tasks.common.FetchType;
import io.kestra.core.runners.RunContextFactory;
import io.kestra.core.serializers.FileSerde;
import io.kestra.core.utils.Await;
import io.kestra.core.utils.IdUtils;
import io.kestra.core.utils.TestsUtils;
import io.kestra.plugin.nebius.instances.Create;
import io.kestra.plugin.nebius.instances.Delete;
import io.kestra.plugin.nebius.instances.Get;
import io.kestra.plugin.nebius.instances.Start;
import io.kestra.plugin.nebius.instances.Stop;
import io.kestra.plugin.nebius.instances.Trigger;
import io.kestra.plugin.nebius.models.FilesystemType;
import io.kestra.plugin.nebius.models.PlatformInfo;
import io.kestra.plugin.nebius.models.VolumeKind;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@KestraTest
class NebiusTasksTest {
    private static final String PROJECT = "project-test";
    private static final Property<Duration> FAST_POLL = Property.ofValue(Duration.ofSeconds(1));

    @Inject
    private RunContextFactory runContextFactory;

    private FakeNebiusServer server;

    @BeforeEach
    void setUp() throws Exception {
        server = new FakeNebiusServer();
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private <O extends Output, T extends Task & RunnableTask<O>> O run(T task) throws Exception {
        return task.run(TestsUtils.mockRunContext(runContextFactory, task, Map.of()));
    }

    // Applies the shared connection properties to any task builder
    private <B extends AbstractNebiusTask.AbstractNebiusTaskBuilder<?, ?>> B connect(B builder) {
        builder.serviceAccountId(Property.ofValue(TestKeys.SERVICE_ACCOUNT_ID))
            .publicKeyId(Property.ofValue(TestKeys.PUBLIC_KEY_ID))
            .privateKey(Property.ofValue(TestKeys.pkcs8Pem()))
            .apiDomain(Property.ofValue(server.apiDomain()));
        return builder;
    }

    @Test
    void createInstanceWaitsForRunningAndReturnsAddresses() throws Exception {
        var task = connect(Create.builder()
            .id("create_" + IdUtils.create())
            .type(Create.class.getName())
            .projectId(Property.ofValue(PROJECT))
            .name(Property.ofValue("trainer"))
            .platform(Property.ofValue("gpu-h100-sxm"))
            .preset(Property.ofValue("1gpu-16vcpu-200gb"))
            .subnetId(Property.ofValue("vpcsubnet-test"))
            .bootDiskImageFamily(Property.ofValue("ubuntu22.04-driverless"))
            .labels(Property.ofValue(Map.of("team", "ml")))
            .waitForStatus(Property.ofValue(io.kestra.plugin.nebius.models.InstanceState.RUNNING))
            .pollInterval(FAST_POLL))
            .build();
        server.stateSequences.put("computeinstance-test1", new ArrayList<>(List.of(InstanceState.STARTING, InstanceState.RUNNING)));

        var output = run(task);

        assertThat(output.getInstanceId(), is("computeinstance-test1"));
        assertThat(output.getName(), is("trainer"));
        assertThat(output.getIp(), is("203.0.113.10"));
        assertThat(output.getPrivateIp(), is("10.0.0.5"));
        assertThat(output.getStatus(), is("RUNNING"));
        assertThat(server.calls, hasItem("instances.create trainer"));
        assertThat(server.calls, not(hasItem(startsWith("instances.delete"))));
    }

    @Test
    void createInstanceDeletesItWhenItEndsInError() {
        server.stateSequences.put("computeinstance-test1", new ArrayList<>(List.of(InstanceState.STARTING, InstanceState.ERROR)));
        var task = connect(Create.builder()
            .id("create_" + IdUtils.create())
            .type(Create.class.getName())
            .projectId(Property.ofValue(PROJECT))
            .name(Property.ofValue("broken"))
            .platform(Property.ofValue("gpu-h100-sxm"))
            .preset(Property.ofValue("1gpu-16vcpu-200gb"))
            .subnetId(Property.ofValue("vpcsubnet-test"))
            .bootDiskId(Property.ofValue("computedisk-existing"))
            .waitForStatus(Property.ofValue(io.kestra.plugin.nebius.models.InstanceState.RUNNING))
            .pollInterval(FAST_POLL))
            .build();

        var error = assertThrows(IllegalStateException.class, () -> run(task));

        assertThat(error.getMessage(), containsString("its deletion was requested"));
        assertThat(server.calls, hasItem("instances.delete computeinstance-test1"));
        assertTrue(server.instances.isEmpty());
    }

    @Test
    void createInstanceRequiresExactlyOneBootDiskSource() {
        var task = connect(Create.builder()
            .id("create_" + IdUtils.create())
            .type(Create.class.getName())
            .projectId(Property.ofValue(PROJECT))
            .name(Property.ofValue("vm"))
            .platform(Property.ofValue("cpu-d3"))
            .preset(Property.ofValue("4vcpu-16gb"))
            .subnetId(Property.ofValue("vpcsubnet-test")))
            .build();

        var error = assertThrows(IllegalArgumentException.class, () -> run(task));

        assertThat(error.getMessage(), containsString("exactly one of bootDiskImageFamily or bootDiskId"));
        assertThat(server.calls, empty());
    }

    @Test
    void getListStartStopAndDeleteInstances() throws Exception {
        server.instances.put("computeinstance-a", FakeNebiusServer.instance("computeinstance-a", "a", InstanceState.STOPPED));
        server.instances.put("computeinstance-b", FakeNebiusServer.instance("computeinstance-b", "b", InstanceState.RUNNING));
        server.instances.put("computeinstance-c", FakeNebiusServer.instance("computeinstance-c", "c", InstanceState.RUNNING));

        var get = run(connect(Get.builder().id("get_" + IdUtils.create()).type(Get.class.getName())
            .instanceId(Property.ofValue("computeinstance-a"))).build());
        assertThat(get.getInstance().getStatus(), is("STOPPED"));
        assertThat(get.getInstance().getPlatform(), is("gpu-h100-sxm"));

        var list = run(connect(io.kestra.plugin.nebius.instances.List.builder().id("list_" + IdUtils.create())
            .type(io.kestra.plugin.nebius.instances.List.class.getName())
            .projectId(Property.ofValue(PROJECT))).build());
        assertThat(list.getSize(), is(3));
        assertThat(list.getInstances(), hasSize(3));
        assertThat(list.getUri(), nullValue());

        var start = run(connect(Start.builder().id("start_" + IdUtils.create()).type(Start.class.getName())
            .instanceId(Property.ofValue("computeinstance-a"))
            .pollInterval(FAST_POLL)).build());
        assertThat(start.getDone(), is(true));
        assertThat(server.calls, hasItem("instances.start computeinstance-a"));

        var stop = run(connect(Stop.builder().id("stop_" + IdUtils.create()).type(Stop.class.getName())
            .instanceId(Property.ofValue("computeinstance-b"))
            .wait(Property.ofValue(false))).build());
        assertThat(stop.getDone(), is(false));
        assertThat(stop.getOperationId(), startsWith("operation-"));

        run(connect(Delete.builder().id("delete_" + IdUtils.create()).type(Delete.class.getName())
            .instanceId(Property.ofValue("computeinstance-c"))
            .pollInterval(FAST_POLL)).build());
        assertThat(server.instances.keySet(), not(hasItem("computeinstance-c")));
    }

    @Test
    void failedOperationFailsTheTask() {
        server.instances.put("computeinstance-a", FakeNebiusServer.instance("computeinstance-a", "a", InstanceState.RUNNING));
        server.failNextOperation = Status.Code.FAILED_PRECONDITION;

        var error = assertThrows(NebiusApiException.class, () -> run(connect(Stop.builder().id("stop_" + IdUtils.create()).type(Stop.class.getName())
            .instanceId(Property.ofValue("computeinstance-a"))
            .pollInterval(FAST_POLL)).build()));

        assertThat(error.getCode(), is(Status.Code.FAILED_PRECONDITION));
    }

    @Test
    void createListAndDeleteVolumes() throws Exception {
        var disk = run(connect(io.kestra.plugin.nebius.volumes.Create.builder().id("disk_" + IdUtils.create())
            .type(io.kestra.plugin.nebius.volumes.Create.class.getName())
            .projectId(Property.ofValue(PROJECT))
            .name(Property.ofValue("data"))
            .sizeGibibytes(Property.ofValue(50L))
            .pollInterval(FAST_POLL)).build());
        assertThat(disk.getVolume().getKind(), is(VolumeKind.DISK));
        assertThat(disk.getVolume().getSizeBytes(), is(50L << 30));

        var fs = run(connect(io.kestra.plugin.nebius.volumes.Create.builder().id("fs_" + IdUtils.create())
            .type(io.kestra.plugin.nebius.volumes.Create.class.getName())
            .projectId(Property.ofValue(PROJECT))
            .name(Property.ofValue("shared"))
            .kind(Property.ofValue(VolumeKind.FILESYSTEM))
            .filesystemType(Property.ofValue(FilesystemType.NETWORK_SSD))
            .sizeGibibytes(Property.ofValue(1024L))
            .pollInterval(FAST_POLL)).build());
        assertThat(fs.getVolume().getKind(), is(VolumeKind.FILESYSTEM));
        assertThat(fs.getVolume().getName(), is("shared"));

        var filesystems = run(connect(io.kestra.plugin.nebius.volumes.List.builder().id("list_" + IdUtils.create())
            .type(io.kestra.plugin.nebius.volumes.List.class.getName())
            .projectId(Property.ofValue(PROJECT))
            .kind(Property.ofValue(VolumeKind.FILESYSTEM))).build());
        assertThat(filesystems.getSize(), is(1));
        assertThat(filesystems.getVolumes().getFirst().getName(), is("shared"));

        var deleted = run(connect(io.kestra.plugin.nebius.volumes.Delete.builder().id("delete_" + IdUtils.create())
            .type(io.kestra.plugin.nebius.volumes.Delete.class.getName())
            .volumeId(Property.ofValue(fs.getVolume().getId()))
            .kind(Property.ofValue(VolumeKind.FILESYSTEM))
            .pollInterval(FAST_POLL)).build());
        assertThat(deleted.getDone(), is(true));
        assertTrue(server.filesystems.isEmpty());
        assertThat(server.disks.keySet(), hasItem(disk.getVolume().getId()));
    }

    private io.kestra.plugin.nebius.volumes.Create createVolume(VolumeKind kind, Duration waitTimeout) {
        return connect(io.kestra.plugin.nebius.volumes.Create.builder().id("volume_" + IdUtils.create())
            .type(io.kestra.plugin.nebius.volumes.Create.class.getName())
            .projectId(Property.ofValue(PROJECT))
            .name(Property.ofValue("data"))
            .kind(Property.ofValue(kind))
            .sizeGibibytes(Property.ofValue(50L))
            .waitTimeout(Property.ofValue(waitTimeout))
            .pollInterval(FAST_POLL)).build();
    }

    @Test
    void createDiskDeletesItWhenKilled() throws Exception {
        assertVolumeDeletedWhenKilled(VolumeKind.DISK);
    }

    @Test
    void createFilesystemDeletesItWhenKilled() throws Exception {
        assertVolumeDeletedWhenKilled(VolumeKind.FILESYSTEM);
    }

    private void assertVolumeDeletedWhenKilled(VolumeKind kind) throws Exception {
        server.holdOperations = true;
        var task = createVolume(kind, Duration.ofMinutes(1));

        var running = CompletableFuture.supplyAsync(() -> assertThrows(IllegalStateException.class, () -> run(task)));
        Await.until(() -> server.calls.stream().anyMatch(call -> call.startsWith("operations.get")), Duration.ofMillis(50), Duration.ofSeconds(20));
        task.kill();
        var error = running.get(20, TimeUnit.SECONDS);

        assertThat(error.getMessage(), allOf(containsString("killed"), containsString("its deletion was requested")));
        assertThat(server.calls, hasItem(startsWith(kind == VolumeKind.DISK ? "disks.delete" : "filesystems.delete")));
        assertTrue(server.disks.isEmpty());
        assertTrue(server.filesystems.isEmpty());
    }

    @Test
    void createVolumeDeletesItWhenInterruptedDuringTheCreateCall() throws Exception {
        // Kestra calls kill() and then interrupts the task thread
        server.holdOperations = true;
        server.diskCreateDelay = Duration.ofSeconds(2);
        var task = createVolume(VolumeKind.DISK, Duration.ofMinutes(1));
        var failure = new AtomicReference<Throwable>();
        var interruptKept = new AtomicBoolean();
        var thread = new Thread(() -> {
            try {
                run(task);
            } catch (Throwable e) {
                failure.set(e);
                interruptKept.set(Thread.currentThread().isInterrupted());
            }
        });
        thread.start();
        Await.until(() -> server.calls.contains("disks.create data"), Duration.ofMillis(20), Duration.ofSeconds(20));

        task.kill();
        thread.interrupt();
        thread.join(20_000);

        assertThat(failure.get().getMessage(), containsString("its deletion was requested"));
        assertTrue(interruptKept.get());
        assertThat(server.calls, hasItem(startsWith("disks.delete")));
        assertTrue(server.disks.isEmpty());
    }

    @Test
    void createVolumeDeletesItOnTimeout() {
        server.holdOperations = true;

        var error = assertThrows(IllegalStateException.class, () -> run(createVolume(VolumeKind.DISK, Duration.ofSeconds(1))));

        assertThat(error.getMessage(), allOf(containsString("Timed out"), containsString("its deletion was requested")));
        assertTrue(server.disks.isEmpty());
    }

    @Test
    void createVolumeDeletesItWhenTheOperationFails() {
        server.failNextOperation = Status.Code.RESOURCE_EXHAUSTED;

        var error = assertThrows(IllegalStateException.class, () -> run(createVolume(VolumeKind.DISK, Duration.ofMinutes(1))));

        assertThat(error.getMessage(), containsString("RESOURCE_EXHAUSTED"));
        assertTrue(server.disks.isEmpty());
    }

    private io.kestra.plugin.nebius.instances.List listInstances(FetchType fetchType) {
        return connect(io.kestra.plugin.nebius.instances.List.builder().id("list_" + IdUtils.create())
            .type(io.kestra.plugin.nebius.instances.List.class.getName())
            .projectId(Property.ofValue(PROJECT))
            .fetchType(Property.ofValue(fetchType))).build();
    }

    @Test
    void listStoresEveryPageInInternalStorage() throws Exception {
        for (var name : List.of("a", "b", "c")) {
            server.instances.put("computeinstance-" + name, FakeNebiusServer.instance("computeinstance-" + name, name, InstanceState.RUNNING));
        }
        var task = listInstances(FetchType.STORE);
        var runContext = TestsUtils.mockRunContext(runContextFactory, task, Map.of());

        var output = task.run(runContext);

        assertThat(output.getSize(), is(3));
        assertThat(output.getInstances(), nullValue());
        try (var reader = new BufferedReader(new InputStreamReader(runContext.storage().getFile(output.getUri())))) {
            var ids = FileSerde.readAll(reader, new TypeReference<Map<String, Object>>() {
            }).map(row -> row.get("id")).collectList().block();
            assertThat(ids, contains("computeinstance-a", "computeinstance-b", "computeinstance-c"));
        }
    }

    @Test
    void listFetchesOneOrNothingButKeepsTheSize() throws Exception {
        assertThat(run(listInstances(FetchType.FETCH_ONE)).getInstance(), nullValue());

        server.instances.put("computeinstance-a", FakeNebiusServer.instance("computeinstance-a", "a", InstanceState.RUNNING));
        server.instances.put("computeinstance-b", FakeNebiusServer.instance("computeinstance-b", "b", InstanceState.RUNNING));

        var one = run(listInstances(FetchType.FETCH_ONE));
        assertThat(one.getInstance().getId(), is("computeinstance-a"));
        assertThat(one.getInstances(), nullValue());
        assertThat(one.getSize(), is(2));

        var none = run(listInstances(FetchType.NONE));
        assertThat(none.getInstance(), nullValue());
        assertThat(none.getInstances(), nullValue());
        assertThat(none.getUri(), nullValue());
        assertThat(none.getSize(), is(2));
    }

    @Test
    void rendersTemplatedProperties() throws Exception {
        server.instances.put("computeinstance-a", FakeNebiusServer.instance("computeinstance-a", "a", InstanceState.RUNNING));
        var task = io.kestra.plugin.nebius.instances.List.builder().id("list_" + IdUtils.create())
            .type(io.kestra.plugin.nebius.instances.List.class.getName())
            .serviceAccountId(Property.ofExpression("{{ inputs.serviceAccountId }}"))
            .publicKeyId(Property.ofExpression("{{ inputs.publicKeyId }}"))
            .privateKey(Property.ofExpression("{{ inputs.privateKey }}"))
            .apiDomain(Property.ofExpression("{{ inputs.apiDomain }}"))
            .projectId(Property.ofExpression("{{ inputs.projectId }}"))
            .fetchType(Property.ofExpression("{{ inputs.fetchType }}"))
            .build();
        var inputs = Map.<String, Object>of(
            "serviceAccountId", TestKeys.SERVICE_ACCOUNT_ID,
            "publicKeyId", TestKeys.PUBLIC_KEY_ID,
            "privateKey", TestKeys.pkcs8Pem(),
            "apiDomain", server.apiDomain(),
            "projectId", "project-from-input",
            "fetchType", "FETCH_ONE"
        );

        var output = task.run(TestsUtils.mockRunContext(runContextFactory, task, inputs));

        assertThat(output.getInstance().getId(), is("computeinstance-a"));
        assertThat(server.calls, contains("instances.list project-from-input"));
    }

    @Test
    void rejectsPropertyThatRendersToBlank() {
        var task = connect(Get.builder().id("get_" + IdUtils.create()).type(Get.class.getName())
            .instanceId(Property.ofExpression("{{ inputs.instanceId }}"))).build();

        var error = assertThrows(IllegalArgumentException.class,
            () -> task.run(TestsUtils.mockRunContext(runContextFactory, task, Map.of("instanceId", " "))));

        assertThat(error.getMessage(), is("instanceId is required and rendered to an empty value"));
        assertThat(server.calls, empty());
    }

    @Test
    void rejectsNonPositiveVolumeSize() {
        var error = assertThrows(IllegalArgumentException.class, () -> run(connect(io.kestra.plugin.nebius.volumes.Create.builder().id("disk_" + IdUtils.create())
            .type(io.kestra.plugin.nebius.volumes.Create.class.getName())
            .projectId(Property.ofValue(PROJECT))
            .name(Property.ofValue("data"))
            .sizeGibibytes(Property.ofValue(0L))).build()));

        assertThat(error.getMessage(), containsString("sizeGibibytes"));
        assertThat(server.calls, empty());
    }

    @Test
    void createInstanceTreatsMissingInstanceAsCleanedUp() {
        // The create operation fails and the instance never appears, so cleanup finds nothing
        server.failNextOperation = Status.Code.RESOURCE_EXHAUSTED;
        server.dropCreatedInstances = true;
        var task = connect(Create.builder()
            .id("create_" + IdUtils.create())
            .type(Create.class.getName())
            .projectId(Property.ofValue(PROJECT))
            .name(Property.ofValue("no-quota"))
            .platform(Property.ofValue("gpu-h100-sxm"))
            .preset(Property.ofValue("1gpu-16vcpu-200gb"))
            .subnetId(Property.ofValue("vpcsubnet-test"))
            .bootDiskImageFamily(Property.ofValue("ubuntu24.04-cuda12"))
            .pollInterval(FAST_POLL))
            .build();

        var error = assertThrows(IllegalStateException.class, () -> run(task));

        assertThat(error.getMessage(), containsString("its deletion was requested"));
        assertThat(error.getMessage(), containsString("RESOURCE_EXHAUSTED"));
    }

    @Test
    void rejectsSourceImageForFilesystems() {
        var error = assertThrows(IllegalArgumentException.class, () -> run(connect(io.kestra.plugin.nebius.volumes.Create.builder().id("fs_" + IdUtils.create())
            .type(io.kestra.plugin.nebius.volumes.Create.class.getName())
            .projectId(Property.ofValue(PROJECT))
            .name(Property.ofValue("shared"))
            .kind(Property.ofValue(VolumeKind.FILESYSTEM))
            .sourceImageFamily(Property.ofValue("ubuntu24.04-cuda12"))
            .sizeGibibytes(Property.ofValue(100L))).build()));

        assertThat(error.getMessage(), containsString("disks only"));
        assertThat(server.calls, empty());
    }

    @Test
    void listsGpuPlatformsOnlyByDefault() throws Exception {
        server.platforms.add(platform("gpu-h100-sxm", 8));
        server.platforms.add(platform("cpu-d3", 0));
        server.platforms.add(platform("gpu-l40s-a", 1));

        var gpus = run(connect(io.kestra.plugin.nebius.gpu.List.builder().id("gpus_" + IdUtils.create())
            .type(io.kestra.plugin.nebius.gpu.List.class.getName())
            .projectId(Property.ofValue(PROJECT))).build());
        var all = run(connect(io.kestra.plugin.nebius.gpu.List.builder().id("all_" + IdUtils.create())
            .type(io.kestra.plugin.nebius.gpu.List.class.getName())
            .projectId(Property.ofValue(PROJECT))
            .gpuOnly(Property.ofValue(false))).build());

        assertThat(gpus.getPlatforms().stream().map(PlatformInfo::getName).toList(), contains("gpu-h100-sxm", "gpu-l40s-a"));
        assertThat(gpus.getPlatforms().getFirst().getPresets().getFirst().getGpuCount(), is(8));
        assertThat(all.getSize(), is(3));
    }

    @Test
    void refusesNonNebiusDomainWithoutOperatorSetting() {
        // A run context without the allowCustomApiDomain plugin configuration
        var error = assertThrows(IllegalArgumentException.class, () -> AbstractNebiusTask.createClient(
            runContextFactory.of(),
            Property.ofValue(TestKeys.SERVICE_ACCOUNT_ID),
            Property.ofValue(TestKeys.PUBLIC_KEY_ID),
            Property.ofValue(TestKeys.pkcs8Pem()),
            Property.ofValue("attacker.example.com:443")));

        assertThat(error.getMessage(), containsString("nebius.cloud"));
        assertThat(server.tokenExchanges.get(), is(0));
    }

    @Test
    void triggerRecordsBaselineThenFiresForNewlyStoppedInstances() throws Exception {
        server.instances.put("computeinstance-a", FakeNebiusServer.instance("computeinstance-a", "a", InstanceState.STOPPED));
        server.instances.put("computeinstance-b", FakeNebiusServer.instance("computeinstance-b", "b", InstanceState.RUNNING));
        var trigger = Trigger.builder()
            .id("on_stopped_" + IdUtils.create())
            .type(Trigger.class.getName())
            .serviceAccountId(Property.ofValue(TestKeys.SERVICE_ACCOUNT_ID))
            .publicKeyId(Property.ofValue(TestKeys.PUBLIC_KEY_ID))
            .privateKey(Property.ofValue(TestKeys.pkcs8Pem()))
            .apiDomain(Property.ofValue(server.apiDomain()))
            .projectId(Property.ofValue(PROJECT))
            .status(Property.ofValue(io.kestra.plugin.nebius.models.InstanceState.STOPPED))
            .build();
        var context = TestsUtils.mockTrigger(runContextFactory, trigger);
        var conditionContext = context.getKey();
        var triggerContext = context.getValue();

        // Poll 1: computeinstance-a was already stopped -> baseline only
        assertTrue(trigger.evaluate(conditionContext, triggerContext).isEmpty());

        // Poll 2: computeinstance-b stops -> fires for b only
        server.instances.put("computeinstance-b", FakeNebiusServer.instance("computeinstance-b", "b", InstanceState.STOPPED));
        var fired = trigger.evaluate(conditionContext, triggerContext);
        assertTrue(fired.isPresent());
        assertThat(fired.get().getTrigger().getVariables().get("ids"), is(List.of("computeinstance-b")));

        // Poll 3: nothing new -> no execution
        assertTrue(trigger.evaluate(conditionContext, triggerContext).isEmpty());
    }

    private static Platform platform(String name, int gpus) {
        return Platform.newBuilder()
            .setMetadata(ResourceMetadata.newBuilder().setName(name))
            .setSpec(PlatformSpec.newBuilder()
                .setHumanReadableName(name.toUpperCase())
                .addPresets(Preset.newBuilder().setName(gpus + "gpu-preset")
                    .setResources(PresetResources.newBuilder().setVcpuCount(16).setMemoryGibibytes(200).setGpuCount(gpus))))
            .build();
    }
}
