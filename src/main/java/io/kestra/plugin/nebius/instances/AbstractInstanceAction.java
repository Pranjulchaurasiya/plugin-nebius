package io.kestra.plugin.nebius.instances;

import ai.nebius.pub.common.v1.Operation;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.nebius.AbstractNebiusTask;
import io.kestra.plugin.nebius.NebiusClient;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

/** Runs one instance operation (start, stop, delete) and optionally waits for it to finish. */
@SuperBuilder
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Getter
@NoArgsConstructor
public abstract class AbstractInstanceAction extends AbstractNebiusTask implements RunnableTask<AbstractInstanceAction.Output> {
    @NotNull
    @PluginProperty(group = "main")
    @Schema(title = "Instance ID", description = "ID of the instance, e.g. `computeinstance-e00...`.")
    private Property<String> instanceId;

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Wait for the operation", description = "When `true` (default), the task waits until the Nebius operation finishes and fails if it fails.")
    private Property<Boolean> wait = Property.ofValue(true);

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Wait timeout", description = "Maximum time to wait for the operation when `wait` is `true`. Defaults to `PT10M`.")
    private Property<Duration> waitTimeout = Property.ofValue(Duration.ofMinutes(10));

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(title = "Poll interval", description = "Interval between operation status checks. Defaults to `PT5S`; values below `PT1S` are raised to `PT1S`.")
    private Property<Duration> pollInterval = Property.ofValue(Duration.ofSeconds(5));

    @Getter(AccessLevel.NONE)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private final AtomicBoolean killed = new AtomicBoolean(false);

    protected abstract Operation start(NebiusClient client, String instanceId);

    protected abstract String verb();

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rId = renderRequired(runContext, this.instanceId, "instanceId");
        var rWait = runContext.render(this.wait).as(Boolean.class).orElse(true);
        var rTimeout = runContext.render(this.waitTimeout).as(Duration.class).orElse(Duration.ofMinutes(10));
        var rPoll = atLeastMinPollInterval(runContext, runContext.render(this.pollInterval).as(Duration.class).orElse(Duration.ofSeconds(5)));

        try (var client = createClient(runContext)) {
            var operation = start(client, rId);
            runContext.logger().info("Requested {} of Nebius instance {} (operation {})", verb(), rId, operation.getId());
            if (rWait) {
                operation = client.awaitOperation(operation, rTimeout, rPoll, killed::get);
                runContext.logger().info("Nebius instance {} {} finished", rId, verb());
            }
            return Output.builder()
                .instanceId(rId)
                .operationId(operation.getId())
                .done(operation.hasFinishedAt())
                .build();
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

        @Schema(title = "Nebius operation ID")
        private final String operationId;

        @Schema(title = "Whether the operation had finished when the task completed")
        private final Boolean done;
    }
}
