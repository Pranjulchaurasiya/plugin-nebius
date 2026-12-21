package io.kestra.plugin.nebius;

import ai.nebius.pub.common.v1.GetOperationRequest;
import ai.nebius.pub.common.v1.Operation;
import ai.nebius.pub.common.v1.OperationServiceGrpc;
import ai.nebius.pub.compute.v1.*;
import io.grpc.CallCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.stub.AbstractStub;
import io.kestra.plugin.nebius.auth.ServiceAccountJwt;
import io.kestra.plugin.nebius.auth.TokenProvider;
import io.kestra.plugin.nebius.models.InstanceInfo;
import io.kestra.plugin.nebius.models.PlatformInfo;
import io.kestra.plugin.nebius.models.VolumeInfo;

import java.io.Closeable;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * gRPC client for the Nebius AI Cloud compute API. Service hosts follow the
 * {@code {service}.{apiDomain}} convention of the official SDKs, e.g. {@code compute.api.nebius.cloud:443}.
 */
public class NebiusClient implements Closeable {
    public static final String DEFAULT_API_DOMAIN = "api.nebius.cloud:443";
    // Operator-only plugin configuration that lifts the apiDomain restriction (mock servers in tests)
    public static final String ALLOW_CUSTOM_API_DOMAIN_CONFIG = "allowCustomApiDomain";

    static final Duration CALL_DEADLINE = Duration.ofSeconds(60);
    static final long PAGE_SIZE = 100;
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final ManagedChannel computeChannel;
    private final ManagedChannel tokenChannel;
    private final CallCredentials credentials;
    private final Clock clock;

    public NebiusClient(String apiDomain, boolean allowCustomDomain, ServiceAccountJwt jwt) {
        this(apiDomain, allowCustomDomain, jwt, Clock.systemUTC());
    }

    NebiusClient(String apiDomain, boolean allowCustomDomain, ServiceAccountJwt jwt, Clock clock) {
        var endpoints = Endpoints.resolve(apiDomain, allowCustomDomain);
        this.clock = clock;
        this.computeChannel = endpoints.channel(endpoints.compute());
        this.tokenChannel = endpoints.compute().equals(endpoints.tokens()) ? computeChannel : endpoints.channel(endpoints.tokens());
        this.credentials = new BearerCredentials(new TokenProvider(jwt, tokenChannel, clock));
    }

    // ---- instances ----

    public InstanceInfo getInstance(String id) {
        return InstanceInfo.of(call("get instance " + id, () -> stub(InstanceServiceGrpc.newBlockingStub(computeChannel))
            .get(GetInstanceRequest.newBuilder().setId(id).build())));
    }

    public Optional<InstanceInfo> findInstance(String id) {
        try {
            return Optional.of(getInstance(id));
        } catch (NebiusApiException e) {
            if (e.isNotFound()) {
                return Optional.empty();
            }
            throw e;
        }
    }

    public List<InstanceInfo> listInstances(String projectId) {
        var stub = InstanceServiceGrpc.newBlockingStub(computeChannel);
        return paginate("list instances", token -> {
            var response = stub(stub).list(ListInstancesRequest.newBuilder()
                .setParentId(projectId).setPageSize(PAGE_SIZE).setPageToken(token).build());
            return new Page<>(response.getItemsList().stream().map(InstanceInfo::of).toList(), response.getNextPageToken());
        });
    }

    public Operation createInstance(CreateInstanceRequest request) {
        return call("create instance " + request.getMetadata().getName(),
            () -> stub(InstanceServiceGrpc.newBlockingStub(computeChannel)).create(request));
    }

    public Operation startInstance(String id) {
        return call("start instance " + id, () -> stub(InstanceServiceGrpc.newBlockingStub(computeChannel))
            .start(StartInstanceRequest.newBuilder().setId(id).build()));
    }

    public Operation stopInstance(String id) {
        return call("stop instance " + id, () -> stub(InstanceServiceGrpc.newBlockingStub(computeChannel))
            .stop(StopInstanceRequest.newBuilder().setId(id).build()));
    }

    public Operation deleteInstance(String id) {
        return call("delete instance " + id, () -> stub(InstanceServiceGrpc.newBlockingStub(computeChannel))
            .delete(DeleteInstanceRequest.newBuilder().setId(id).build()));
    }

    // ---- disks and filesystems ----

    public VolumeInfo getDisk(String id) {
        return VolumeInfo.of(call("get disk " + id, () -> stub(DiskServiceGrpc.newBlockingStub(computeChannel))
            .get(GetDiskRequest.newBuilder().setId(id).build())));
    }

    public List<VolumeInfo> listDisks(String projectId) {
        var stub = DiskServiceGrpc.newBlockingStub(computeChannel);
        return paginate("list disks", token -> {
            var response = stub(stub).list(ListDisksRequest.newBuilder()
                .setParentId(projectId).setPageSize(PAGE_SIZE).setPageToken(token).build());
            return new Page<>(response.getItemsList().stream().map(VolumeInfo::of).toList(), response.getNextPageToken());
        });
    }

    public Operation createDisk(CreateDiskRequest request) {
        return call("create disk " + request.getMetadata().getName(),
            () -> stub(DiskServiceGrpc.newBlockingStub(computeChannel)).create(request));
    }

    public Operation deleteDisk(String id) {
        return call("delete disk " + id, () -> stub(DiskServiceGrpc.newBlockingStub(computeChannel))
            .delete(DeleteDiskRequest.newBuilder().setId(id).build()));
    }

    public VolumeInfo getFilesystem(String id) {
        return VolumeInfo.of(call("get filesystem " + id, () -> stub(FilesystemServiceGrpc.newBlockingStub(computeChannel))
            .get(GetFilesystemRequest.newBuilder().setId(id).build())));
    }

    public List<VolumeInfo> listFilesystems(String projectId) {
        var stub = FilesystemServiceGrpc.newBlockingStub(computeChannel);
        return paginate("list filesystems", token -> {
            var response = stub(stub).list(ListFilesystemsRequest.newBuilder()
                .setParentId(projectId).setPageSize(PAGE_SIZE).setPageToken(token).build());
            return new Page<>(response.getItemsList().stream().map(VolumeInfo::of).toList(), response.getNextPageToken());
        });
    }

    public Operation createFilesystem(CreateFilesystemRequest request) {
        return call("create filesystem " + request.getMetadata().getName(),
            () -> stub(FilesystemServiceGrpc.newBlockingStub(computeChannel)).create(request));
    }

    public Operation deleteFilesystem(String id) {
        return call("delete filesystem " + id, () -> stub(FilesystemServiceGrpc.newBlockingStub(computeChannel))
            .delete(DeleteFilesystemRequest.newBuilder().setId(id).build()));
    }

    // ---- platforms ----

    public List<PlatformInfo> listPlatforms(String projectId) {
        var stub = PlatformServiceGrpc.newBlockingStub(computeChannel);
        return paginate("list platforms", token -> {
            var response = stub(stub).list(ListPlatformsRequest.newBuilder()
                .setParentId(projectId).setPageSize(PAGE_SIZE).setPageToken(token).build());
            return new Page<>(response.getItemsList().stream().map(PlatformInfo::of).toList(), response.getNextPageToken());
        });
    }

    // ---- operations ----

    /**
     * Polls {@code nebius.common.v1.OperationService/Get} on the compute endpoint until the operation has
     * {@code finished_at} set, then fails if its status is not OK.
     */
    public Operation awaitOperation(Operation operation, Duration timeout, Duration pollInterval, BooleanSupplier killed) {
        var deadline = clock.instant().plus(timeout);
        var current = operation;
        var stub = OperationServiceGrpc.newBlockingStub(computeChannel);
        while (!current.hasFinishedAt()) {
            if (killed.getAsBoolean()) {
                throw new IllegalStateException("Task was killed while waiting for Nebius operation " + operation.getId());
            }
            var remaining = Duration.between(clock.instant(), deadline);
            if (remaining.isNegative() || remaining.isZero()) {
                throw new IllegalStateException("Timed out after " + timeout + " waiting for Nebius operation "
                    + operation.getId() + " (" + operation.getDescription() + ")");
            }
            sleep(min(pollInterval, remaining));
            var id = operation.getId();
            current = call("get operation " + id, () -> stub(stub).get(GetOperationRequest.newBuilder().setId(id).build()));
        }
        if (current.hasStatus() && current.getStatus().getCode() != Status.Code.OK.value()) {
            var code = Status.fromCodeValue(current.getStatus().getCode()).getCode();
            throw new NebiusApiException(code, "Nebius operation " + current.getId() + " (" + current.getDescription()
                + ") failed with " + code + ": " + current.getStatus().getMessage(), null);
        }
        return current;
    }

    // ---- plumbing ----

    private <S extends AbstractStub<S>> S stub(S stub) {
        return stub.withCallCredentials(credentials).withDeadlineAfter(CALL_DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
    }

    static <T> T call(String action, Supplier<T> rpc) {
        try {
            return rpc.get();
        } catch (StatusRuntimeException e) {
            var status = e.getStatus();
            var hint = switch (status.getCode()) {
                case UNAUTHENTICATED -> " Check the service account credentials.";
                case PERMISSION_DENIED -> " Check that the service account has access to the project.";
                case NOT_FOUND -> " Check the resource or project ID.";
                case RESOURCE_EXHAUSTED -> " A quota or capacity limit was reached.";
                default -> "";
            };
            throw new NebiusApiException(status.getCode(),
                "Nebius API call to " + action + " failed with " + status.getCode()
                    + (status.getDescription() != null ? ": " + status.getDescription() : "") + "." + hint,
                e);
        }
    }

    private static <T> List<T> paginate(String action, Function<String, Page<T>> fetch) {
        var items = new ArrayList<T>();
        var token = "";
        do {
            var pageToken = token;
            var page = call(action, () -> fetch.apply(pageToken));
            items.addAll(page.items());
            token = page.nextPageToken();
        } while (token != null && !token.isEmpty());
        return List.copyOf(items);
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a Nebius operation", e);
        }
    }

    @Override
    public void close() {
        shutdown(computeChannel);
        if (tokenChannel != computeChannel) {
            shutdown(tokenChannel);
        }
    }

    private static void shutdown(ManagedChannel channel) {
        channel.shutdown();
        try {
            if (!channel.awaitTermination(5, TimeUnit.SECONDS)) {
                channel.shutdownNow();
            }
        } catch (InterruptedException e) {
            channel.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private record Page<T>(List<T> items, String nextPageToken) {
    }

    /** Resolved gRPC targets for the services the plugin uses. */
    record Endpoints(String compute, String tokens, boolean plaintext) {
        static Endpoints resolve(String apiDomain, boolean allowCustom) {
            var domain = (apiDomain == null || apiDomain.isBlank() ? DEFAULT_API_DOMAIN : apiDomain.trim()).toLowerCase();
            var hostPort = parseHostPort(domain);
            if (allowCustom) {
                // Mock or proxy endpoint: every service on the given address, plaintext only on loopback
                var loopback = hostPort.host().equals("localhost") || hostPort.host().equals("127.0.0.1");
                return new Endpoints(hostPort.toString(), hostPort.toString(), loopback);
            }
            var host = hostPort.host();
            if (!host.equals("nebius.cloud") && !host.endsWith(".nebius.cloud")) {
                throw new IllegalArgumentException("apiDomain must be a nebius.cloud domain (default " + DEFAULT_API_DOMAIN + ")");
            }
            return new Endpoints("compute." + hostPort, "tokens.iam." + hostPort, false);
        }

        private static HostPort parseHostPort(String domain) {
            URI uri;
            try {
                uri = URI.create("grpc://" + domain);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("apiDomain must look like host[:port], got '" + domain + "'");
            }
            if (uri.getHost() == null || uri.getUserInfo() != null || (uri.getPath() != null && !uri.getPath().isEmpty())
                || uri.getQuery() != null || uri.getFragment() != null) {
                throw new IllegalArgumentException("apiDomain must look like host[:port], got '" + domain + "'");
            }
            return new HostPort(uri.getHost(), uri.getPort() > 0 ? uri.getPort() : 443);
        }

        ManagedChannel channel(String target) {
            var hostPort = parseHostPort(target);
            var builder = NettyChannelBuilder.forAddress(hostPort.host(), hostPort.port());
            if (plaintext) {
                builder.usePlaintext();
            } else {
                builder.useTransportSecurity();
            }
            return builder.build();
        }
    }

    private record HostPort(String host, int port) {
        @Override
        public String toString() {
            return host + ":" + port;
        }
    }

    /** Adds {@code Authorization: Bearer <IAM token>} to every call, fetching or refreshing the token as needed. */
    private static final class BearerCredentials extends CallCredentials {
        private final TokenProvider tokens;

        private BearerCredentials(TokenProvider tokens) {
            this.tokens = tokens;
        }

        @Override
        public void applyRequestMetadata(RequestInfo requestInfo, Executor appExecutor, MetadataApplier applier) {
            appExecutor.execute(() -> {
                try {
                    var headers = new Metadata();
                    headers.put(AUTHORIZATION, "Bearer " + tokens.accessToken());
                    applier.apply(headers);
                } catch (RuntimeException e) {
                    applier.fail(Status.UNAUTHENTICATED.withDescription(e.getMessage()).withCause(e));
                }
            });
        }
    }
}
