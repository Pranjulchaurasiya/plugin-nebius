package io.kestra.plugin.nebius;

import ai.nebius.pub.common.v1.Operation;
import io.kestra.core.exceptions.IllegalVariableEvaluationException;
import io.kestra.core.models.WorkerJobLifecycle;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContext;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Base for tasks that start a Nebius operation and can wait for it. */
@SuperBuilder
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Getter
@NoArgsConstructor
public abstract class AbstractNebiusOperationTask extends AbstractNebiusTask implements WorkerJobLifecycle {
    private static final Duration DEFAULT_WAIT_TIMEOUT = Duration.ofMinutes(15);
    private static final Duration DEFAULT_POLL_INTERVAL = Duration.ofSeconds(5);
    private static final Duration MIN_POLL_INTERVAL = Duration.ofSeconds(1);

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(
        title = "Wait timeout",
        description = """
            Maximum total time the task waits. Defaults to `PT15M`.
            """
    )
    private Property<Duration> waitTimeout = Property.ofValue(DEFAULT_WAIT_TIMEOUT);

    @Builder.Default
    @PluginProperty(group = "advanced")
    @Schema(
        title = "Poll interval",
        description = """
            Interval between status checks. Defaults to `PT5S`; values below `PT1S` are raised to `PT1S`.
            """
    )
    private Property<Duration> pollInterval = Property.ofValue(DEFAULT_POLL_INTERVAL);

    @Getter(AccessLevel.NONE)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private final AtomicBoolean killed = new AtomicBoolean(false);

    @Override
    public void kill() {
        killed.set(true);
    }

    protected WaitSettings renderWait(RunContext runContext) throws IllegalVariableEvaluationException {
        var rTimeout = runContext.render(this.waitTimeout).as(Duration.class).orElse(DEFAULT_WAIT_TIMEOUT);
        var rInterval = runContext.render(this.pollInterval).as(Duration.class).orElse(DEFAULT_POLL_INTERVAL);
        if (rInterval.compareTo(MIN_POLL_INTERVAL) < 0) {
            runContext.logger().warn("pollInterval {} is below the {} minimum, using {}", rInterval, MIN_POLL_INTERVAL, MIN_POLL_INTERVAL);
            rInterval = MIN_POLL_INTERVAL;
        }
        return new WaitSettings(rTimeout, rInterval);
    }

    protected Operation awaitOperation(NebiusClient client, Operation operation, WaitSettings wait) {
        return client.awaitOperation(operation, wait.timeout(), wait.interval(), killed::get);
    }

    /**
     * Sends a create request without letting a kill interrupt it: a cancelled call could leave a resource whose ID is
     * unknown. The call deadline of the client bounds the wait.
     */
    protected static Operation createUninterruptibly(Supplier<Operation> request) {
        try {
            return CompletableFuture.supplyAsync(request, Thread::startVirtualThread).join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw e;
        }
    }

    protected void failIfKilled(String resource) {
        if (killed.get()) {
            throw new IllegalStateException("Task was killed while creating " + resource);
        }
    }

    /** Requests the deletion of a resource whose creation failed or was killed, and returns the exception to throw. */
    protected static IllegalStateException cleanUpFailedCreate(
        Logger logger,
        String kind,
        String id,
        Consumer<String> delete,
        Exception cause
    ) {
        // An interrupted thread would make the delete call fail, so the flag is restored afterwards
        var interrupted = Thread.interrupted() || cause instanceof InterruptedException;
        var cleanedUp = deleteQuietly(logger, kind, id, delete);
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        return new IllegalStateException("Failed while creating Nebius " + kind + " " + id + "; "
            + (cleanedUp ? "its deletion was requested, or it was never created" : "deletion failed, delete it manually") + ": " + cause.getMessage(), cause);
    }

    private static boolean deleteQuietly(Logger logger, String kind, String id, Consumer<String> delete) {
        if (id.isEmpty()) {
            logger.error("Nebius returned no ID for the {}; check the project and delete it manually if it exists", kind);
            return false;
        }
        try {
            delete.accept(id);
            logger.warn("Requested deletion of Nebius {} {} after a failed or killed create", kind, id);
            return true;
        } catch (Exception e) {
            if (e instanceof NebiusApiException apiException && apiException.isNotFound()) {
                logger.info("Nebius {} {} does not exist, nothing to clean up", kind, id);
                return true;
            }
            logger.error("Could not delete Nebius {} {}; delete it manually: {}", kind, id, e.getMessage(), e);
            return false;
        }
    }

    protected record WaitSettings(Duration timeout, Duration interval) {
    }
}
