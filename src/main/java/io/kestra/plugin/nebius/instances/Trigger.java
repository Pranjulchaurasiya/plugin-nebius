package io.kestra.plugin.nebius.instances;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.conditions.ConditionContext;
import io.kestra.core.models.executions.Execution;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.triggers.AbstractTrigger;
import io.kestra.core.models.triggers.PollingTriggerInterface;
import io.kestra.core.models.triggers.TriggerContext;
import io.kestra.core.models.triggers.TriggerOutput;
import io.kestra.core.models.triggers.TriggerService;
import io.kestra.core.storages.kv.KVMetadata;
import io.kestra.core.storages.kv.KVStore;
import io.kestra.core.storages.kv.KVValueAndMetadata;
import io.kestra.plugin.nebius.AbstractNebiusTask;
import io.kestra.plugin.nebius.ConnectionDocs;
import io.kestra.plugin.nebius.NebiusClient;
import io.kestra.plugin.nebius.models.InstanceInfo;
import io.kestra.plugin.nebius.models.InstanceState;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@SuperBuilder
@ToString
@EqualsAndHashCode
@Getter
@NoArgsConstructor
@Schema(
    title = "Trigger when Nebius instances enter a state",
    description = """
        Polls the instances of a Nebius project and starts an execution when one or more instances newly enter the
        given state, for example `STOPPED` or `ERROR`. The IDs already in that state are kept in the namespace KV store,
        per flow and trigger, so each transition fires once. Instances already in the state at the first poll are recorded
        without firing.
        """
)
@Plugin(
    examples = {
        @Example(
            title = "React when an instance stops",
            full = true,
            code = """
                id: nebius_state
                namespace: company.team

                tasks:
                  - id: handle
                    type: io.kestra.plugin.core.log.Log
                    message: "Instances stopped: {{ trigger.ids }}"

                triggers:
                  - id: on_stopped
                    type: io.kestra.plugin.nebius.instances.Trigger
                    serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
                    publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
                    privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
                    projectId: project-e00example
                    status: STOPPED
                    interval: PT5M
                """
        )
    }
)
public class Trigger extends AbstractTrigger implements PollingTriggerInterface, TriggerOutput<Trigger.Output> {
    @Builder.Default
    private final Duration interval = Duration.ofMinutes(5);

    @NotNull
    @PluginProperty(group = "connection")
    @Schema(title = ConnectionDocs.SERVICE_ACCOUNT_ID_TITLE, description = ConnectionDocs.SERVICE_ACCOUNT_ID)
    private Property<String> serviceAccountId;

    @NotNull
    @PluginProperty(group = "connection")
    @Schema(title = ConnectionDocs.PUBLIC_KEY_ID_TITLE, description = ConnectionDocs.PUBLIC_KEY_ID)
    private Property<String> publicKeyId;

    @NotNull
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    @PluginProperty(group = "connection", secret = true)
    @Schema(title = ConnectionDocs.PRIVATE_KEY_TITLE, description = ConnectionDocs.PRIVATE_KEY)
    private Property<String> privateKey;

    @Builder.Default
    @PluginProperty(group = "connection")
    @Schema(title = ConnectionDocs.API_DOMAIN_TITLE, description = ConnectionDocs.API_DOMAIN)
    private Property<String> apiDomain = Property.ofValue(NebiusClient.DEFAULT_API_DOMAIN);

    @NotNull
    @PluginProperty(group = "main")
    @Schema(
        title = "Project ID",
        description = """
            ID of the Nebius project (parent) to watch, e.g. `project-e00...`.
            """
    )
    private Property<String> projectId;

    @NotNull
    @PluginProperty(group = "main")
    @Schema(
        title = "State to watch",
        description = """
            The trigger fires when instances enter this state, e.g. `STOPPED`.
            """
    )
    private Property<InstanceState> status;

    @PluginProperty(group = "advanced")
    @Schema(
        title = "Instance IDs",
        description = """
            Optional list of instance IDs to watch. When empty, every instance in the project is watched.
            """
    )
    private Property<java.util.List<String>> instanceIds;

    @Override
    public Optional<Execution> evaluate(ConditionContext conditionContext, TriggerContext context) throws Exception {
        var runContext = conditionContext.getRunContext();
        var rProjectId = AbstractNebiusTask.renderRequired(runContext, this.projectId, "projectId");
        var rStatus = runContext.render(this.status).as(InstanceState.class)
            .orElseThrow(() -> new IllegalArgumentException("status is required"));
        var rInstanceIds = Set.copyOf(runContext.render(this.instanceIds).asList(String.class));

        java.util.List<InstanceInfo> matching;
        try (var client = AbstractNebiusTask.createClient(runContext, serviceAccountId, publicKeyId, privateKey, apiDomain)) {
            matching = client.listInstances(rProjectId).stream()
                .filter(i -> rInstanceIds.isEmpty() || rInstanceIds.contains(i.getId()))
                .filter(i -> rStatus.name().equals(i.getStatus()))
                .toList();
        }

        var key = stateKey(context.getFlowId(), this.getId(), rProjectId, rStatus.name());
        var kv = runContext.namespaceKv(context.getNamespace());
        var previous = readState(kv, key);
        var currentIds = matching.stream().map(InstanceInfo::getId).collect(Collectors.toCollection(LinkedHashSet::new));
        if (previous.isEmpty()) {
            saveState(kv, key, currentIds);
            runContext.logger().info("First poll: recorded {} instance(s) already {} without firing", currentIds.size(), rStatus);
            return Optional.empty();
        }

        var entered = matching.stream().filter(i -> !previous.get().contains(i.getId())).toList();
        if (entered.isEmpty()) {
            if (!previous.get().equals(currentIds)) {
                saveState(kv, key, currentIds);
            }
            return Optional.empty();
        }
        runContext.logger().info("{} Nebius instance(s) entered {}", entered.size(), rStatus);
        var output = Output.builder()
            .ids(entered.stream().map(InstanceInfo::getId).toList())
            .instances(entered)
            .build();
        // Saved only once the execution is built: a failure before this point fires again on the next poll
        var execution = TriggerService.generateExecution(this, conditionContext, context, output);
        saveState(kv, key, currentIds);
        return Optional.of(execution);
    }

    private static void saveState(KVStore kv, String key, Set<String> ids) throws Exception {
        kv.put(key, new KVValueAndMetadata(new KVMetadata(null, (Duration) null), String.join(",", ids)));
    }

    // Length-prefixed so different (flow, trigger, project, state) combinations never share a key,
    // and editing projectId or status starts from a fresh baseline instead of firing for the old one
    static String stateKey(String flowId, String triggerId, String projectId, String status) {
        var key = new StringBuilder("nebius_instances");
        for (var part : java.util.List.of(flowId, triggerId, projectId, status)) {
            key.append('_').append(part.length()).append('_').append(part);
        }
        return key.toString();
    }

    // Empty Optional: never polled. KV errors propagate so the poll is retried instead of re-firing.
    private static Optional<Set<String>> readState(KVStore kv, String key) throws Exception {
        var value = kv.getValue(key);
        if (value.isEmpty() || value.get().value() == null) {
            return Optional.empty();
        }
        var raw = value.get().value().toString().trim();
        if (raw.isEmpty()) {
            return Optional.of(Set.of());
        }
        return Optional.of(new LinkedHashSet<>(Arrays.asList(raw.split(","))));
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(
            title = "IDs of the instances that entered the state since the last poll",
            description = """
                Shortcut for the `id` of each entry in `instances`, for use in templates as `{{ trigger.ids }}`.
                """
        )
        private final java.util.List<String> ids;

        @Schema(title = "Instances that entered the state since the last poll")
        private final java.util.List<InstanceInfo> instances;
    }
}
