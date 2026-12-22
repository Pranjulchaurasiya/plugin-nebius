package io.kestra.plugin.nebius;

import ai.nebius.pub.common.v1.Operation;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.util.function.Function;

/** Base for tasks that run one operation on an existing resource (start, stop, delete). */
@SuperBuilder
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Getter
@NoArgsConstructor
public abstract class AbstractNebiusAction extends AbstractNebiusOperationTask implements RunnableTask<AbstractNebiusAction.Output> {
    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(
        title = "Wait for the operation",
        description = """
            When `true` (default), the task waits until the Nebius operation finishes and fails if it fails.
            """
    )
    private Property<Boolean> wait = Property.ofValue(true);

    protected Output execute(RunContext runContext, String verb, String resource, Function<NebiusClient, Operation> request) throws Exception {
        var rWait = runContext.render(this.wait).as(Boolean.class).orElse(true);
        var waitSettings = renderWait(runContext);

        try (var client = createClient(runContext)) {
            var operation = request.apply(client);
            runContext.logger().info("Requested {} of Nebius {} (operation {})", verb, resource, operation.getId());
            if (rWait) {
                operation = awaitOperation(client, operation, waitSettings);
                runContext.logger().info("Nebius {} {} finished", resource, verb);
            }
            return Output.builder()
                .operationId(operation.getId())
                .done(operation.hasFinishedAt())
                .build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "Nebius operation ID")
        private final String operationId;

        @Schema(title = "Whether the operation had finished when the task completed")
        private final Boolean done;
    }
}
