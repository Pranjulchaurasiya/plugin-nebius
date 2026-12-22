package io.kestra.plugin.nebius;

import ai.nebius.pub.common.v1.GetOperationRequest;
import ai.nebius.pub.common.v1.Operation;
import ai.nebius.pub.common.v1.OperationServiceGrpc;
import ai.nebius.pub.common.v1.ResourceMetadata;
import ai.nebius.pub.compute.v1.*;
import ai.nebius.pub.iam.v1.CreateTokenResponse;
import ai.nebius.pub.iam.v1.ExchangeTokenRequest;
import ai.nebius.pub.iam.v1.TokenExchangeServiceGrpc;
import com.google.protobuf.Timestamp;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * In-memory stand-in for the Nebius token, compute and operation gRPC services, served in plaintext on 127.0.0.1.
 * Mutating calls return an unfinished operation that finishes on the first OperationService/Get.
 */
public class FakeNebiusServer implements AutoCloseable {
    public static final String ACCESS_TOKEN = "test-iam-token";
    static final int PAGE_SIZE = 2;
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    public final Map<String, Instance> instances = Collections.synchronizedMap(new LinkedHashMap<>());
    public final Map<String, Disk> disks = Collections.synchronizedMap(new LinkedHashMap<>());
    public final Map<String, Filesystem> filesystems = Collections.synchronizedMap(new LinkedHashMap<>());
    public final List<Platform> platforms = new CopyOnWriteArrayList<>();
    /** States returned by successive InstanceService/Get calls for an instance; the last one sticks. */
    public final Map<String, List<InstanceStatus.InstanceState>> stateSequences = new ConcurrentHashMap<>();
    public final List<String> calls = new CopyOnWriteArrayList<>();
    public final List<String> subjectTokens = new CopyOnWriteArrayList<>();
    public final AtomicInteger tokenExchanges = new AtomicInteger();
    /** When set, the next operation finishes with this error code. */
    public volatile Status.Code failNextOperation;
    /** When true, InstanceService/Create returns an operation but stores no instance (as when creation fails early). */
    public volatile boolean dropCreatedInstances;
    /** When true, operations never finish. */
    public volatile boolean holdOperations;
    /** Delay before DiskService/Create stores the disk and answers. */
    public volatile Duration diskCreateDelay = Duration.ZERO;

    private final Map<String, Operation> operations = new ConcurrentHashMap<>();
    private final AtomicInteger ids = new AtomicInteger();
    private final Server server;

    public FakeNebiusServer() throws IOException {
        var auth = new BearerCheck();
        server = NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", 0))
            .addService(new Tokens())
            .addService(ServerInterceptors.intercept(new Instances(), auth))
            .addService(ServerInterceptors.intercept(new Disks(), auth))
            .addService(ServerInterceptors.intercept(new Filesystems(), auth))
            .addService(ServerInterceptors.intercept(new Platforms(), auth))
            .addService(ServerInterceptors.intercept(new Operations(), auth))
            .build()
            .start();
    }

    public String apiDomain() {
        return "127.0.0.1:" + server.getPort();
    }

    public static Instance instance(String id, String name, InstanceStatus.InstanceState state) {
        return Instance.newBuilder()
            .setMetadata(ResourceMetadata.newBuilder().setId(id).setName(name).setParentId("project-test")
                .setCreatedAt(Timestamp.newBuilder().setSeconds(1_766_300_000L)))
            .setSpec(InstanceSpec.newBuilder().setResources(ResourcesSpec.newBuilder().setPlatform("gpu-h100-sxm").setPreset("1gpu-16vcpu-200gb")))
            .setStatus(InstanceStatus.newBuilder().setState(state)
                .addNetworkInterfaces(NetworkInterfaceStatus.newBuilder()
                    .setName("eth0")
                    .setIpAddress(IPAddressStatus.newBuilder().setAddress("10.0.0.5/32"))
                    .setPublicIpAddress(PublicIPAddressStatus.newBuilder().setAddress("203.0.113.10/32"))))
            .build();
    }

    private String nextId(String prefix) {
        return prefix + "-test" + ids.incrementAndGet();
    }

    private Operation startOperation(String description, String resourceId) {
        var op = Operation.newBuilder()
            .setId(nextId("operation"))
            .setDescription(description)
            .setResourceId(resourceId)
            .build();
        operations.put(op.getId(), op);
        return op;
    }

    private Operation finish(Operation op) {
        var builder = op.toBuilder().setFinishedAt(Timestamp.newBuilder().setSeconds(1_766_300_100L));
        var failure = failNextOperation;
        if (failure != null) {
            failNextOperation = null;
            builder.setStatus(com.google.rpc.Status.newBuilder().setCode(failure.value()).setMessage("simulated failure"));
        }
        return builder.build();
    }

    private static <T, R> void page(List<T> all, String token, Function<List<T>, R> build, StreamObserver<R> observer) {
        var start = firstIndex(token);
        var end = Math.min(start + PAGE_SIZE, all.size());
        observer.onNext(build.apply(all.subList(start, end)));
        observer.onCompleted();
    }

    private static String next(int start, int total) {
        var end = start + PAGE_SIZE;
        return end < total ? String.valueOf(end) : "";
    }

    private static int firstIndex(String token) {
        return token.isEmpty() ? 0 : Integer.parseInt(token);
    }

    private static <T> void notFound(StreamObserver<T> observer, String id) {
        observer.onError(Status.NOT_FOUND.withDescription("resource " + id + " not found").asRuntimeException());
    }

    @Override
    public void close() {
        server.shutdownNow();
    }

    private final class Tokens extends TokenExchangeServiceGrpc.TokenExchangeServiceImplBase {
        @Override
        public void exchange(ExchangeTokenRequest request, StreamObserver<CreateTokenResponse> observer) {
            tokenExchanges.incrementAndGet();
            subjectTokens.add(request.getSubjectToken());
            observer.onNext(CreateTokenResponse.newBuilder()
                .setAccessToken(ACCESS_TOKEN).setTokenType("Bearer").setExpiresIn(3600)
                .setIssuedTokenType("urn:ietf:params:oauth:token-type:access_token").build());
            observer.onCompleted();
        }
    }

    private final class Instances extends InstanceServiceGrpc.InstanceServiceImplBase {
        @Override
        public void get(GetInstanceRequest request, StreamObserver<Instance> observer) {
            calls.add("instances.get " + request.getId());
            var instance = instances.get(request.getId());
            if (instance == null) {
                notFound(observer, request.getId());
                return;
            }
            var sequence = stateSequences.get(request.getId());
            if (sequence != null && !sequence.isEmpty()) {
                var state = sequence.size() > 1 ? sequence.removeFirst() : sequence.getFirst();
                instance = instance.toBuilder().setStatus(instance.getStatus().toBuilder().setState(state)).build();
                instances.put(request.getId(), instance);
            }
            observer.onNext(instance);
            observer.onCompleted();
        }

        @Override
        public void list(ListInstancesRequest request, StreamObserver<ListInstancesResponse> observer) {
            calls.add("instances.list " + request.getParentId());
            var all = new ArrayList<>(instances.values());
            var start = firstIndex(request.getPageToken());
            page(all, request.getPageToken(), items -> ListInstancesResponse.newBuilder()
                .addAllItems(items).setNextPageToken(next(start, all.size())).build(), observer);
        }

        @Override
        public void create(CreateInstanceRequest request, StreamObserver<Operation> observer) {
            calls.add("instances.create " + request.getMetadata().getName());
            var id = nextId("computeinstance");
            if (!dropCreatedInstances) {
                instances.put(id, instance(id, request.getMetadata().getName(), InstanceStatus.InstanceState.STARTING).toBuilder()
                    .setSpec(request.getSpec())
                    .build());
            }
            observer.onNext(startOperation("create instance", id));
            observer.onCompleted();
        }

        @Override
        public void start(StartInstanceRequest request, StreamObserver<Operation> observer) {
            calls.add("instances.start " + request.getId());
            observer.onNext(startOperation("start instance", request.getId()));
            observer.onCompleted();
        }

        @Override
        public void stop(StopInstanceRequest request, StreamObserver<Operation> observer) {
            calls.add("instances.stop " + request.getId());
            observer.onNext(startOperation("stop instance", request.getId()));
            observer.onCompleted();
        }

        @Override
        public void delete(DeleteInstanceRequest request, StreamObserver<Operation> observer) {
            calls.add("instances.delete " + request.getId());
            if (instances.remove(request.getId()) == null) {
                notFound(observer, request.getId());
                return;
            }
            observer.onNext(startOperation("delete instance", request.getId()));
            observer.onCompleted();
        }
    }

    private final class Disks extends DiskServiceGrpc.DiskServiceImplBase {
        @Override
        public void get(GetDiskRequest request, StreamObserver<Disk> observer) {
            var disk = disks.get(request.getId());
            if (disk == null) {
                notFound(observer, request.getId());
                return;
            }
            observer.onNext(disk);
            observer.onCompleted();
        }

        @Override
        public void list(ListDisksRequest request, StreamObserver<ListDisksResponse> observer) {
            var all = new ArrayList<>(disks.values());
            var start = firstIndex(request.getPageToken());
            page(all, request.getPageToken(), items -> ListDisksResponse.newBuilder()
                .addAllItems(items).setNextPageToken(next(start, all.size())).build(), observer);
        }

        @Override
        public void create(CreateDiskRequest request, StreamObserver<Operation> observer) {
            calls.add("disks.create " + request.getMetadata().getName());
            try {
                Thread.sleep(diskCreateDelay.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            var id = nextId("computedisk");
            disks.put(id, Disk.newBuilder()
                .setMetadata(request.getMetadata().toBuilder().setId(id))
                .setSpec(request.getSpec())
                .setStatus(DiskStatus.newBuilder().setState(DiskStatus.State.READY).setSizeBytes(request.getSpec().getSizeGibibytes() << 30))
                .build());
            observer.onNext(startOperation("create disk", id));
            observer.onCompleted();
        }

        @Override
        public void delete(DeleteDiskRequest request, StreamObserver<Operation> observer) {
            calls.add("disks.delete " + request.getId());
            if (disks.remove(request.getId()) == null) {
                notFound(observer, request.getId());
                return;
            }
            observer.onNext(startOperation("delete disk", request.getId()));
            observer.onCompleted();
        }
    }

    private final class Filesystems extends FilesystemServiceGrpc.FilesystemServiceImplBase {
        @Override
        public void get(GetFilesystemRequest request, StreamObserver<Filesystem> observer) {
            var filesystem = filesystems.get(request.getId());
            if (filesystem == null) {
                notFound(observer, request.getId());
                return;
            }
            observer.onNext(filesystem);
            observer.onCompleted();
        }

        @Override
        public void list(ListFilesystemsRequest request, StreamObserver<ListFilesystemsResponse> observer) {
            var all = new ArrayList<>(filesystems.values());
            var start = firstIndex(request.getPageToken());
            page(all, request.getPageToken(), items -> ListFilesystemsResponse.newBuilder()
                .addAllItems(items).setNextPageToken(next(start, all.size())).build(), observer);
        }

        @Override
        public void create(CreateFilesystemRequest request, StreamObserver<Operation> observer) {
            calls.add("filesystems.create " + request.getMetadata().getName());
            var id = nextId("computefilesystem");
            filesystems.put(id, Filesystem.newBuilder()
                .setMetadata(request.getMetadata().toBuilder().setId(id))
                .setSpec(request.getSpec())
                .setStatus(FilesystemStatus.newBuilder().setState(FilesystemStatus.State.READY).setSizeBytes(request.getSpec().getSizeGibibytes() << 30))
                .build());
            observer.onNext(startOperation("create filesystem", id));
            observer.onCompleted();
        }

        @Override
        public void delete(DeleteFilesystemRequest request, StreamObserver<Operation> observer) {
            calls.add("filesystems.delete " + request.getId());
            if (filesystems.remove(request.getId()) == null) {
                notFound(observer, request.getId());
                return;
            }
            observer.onNext(startOperation("delete filesystem", request.getId()));
            observer.onCompleted();
        }
    }

    private final class Platforms extends PlatformServiceGrpc.PlatformServiceImplBase {
        @Override
        public void list(ListPlatformsRequest request, StreamObserver<ListPlatformsResponse> observer) {
            calls.add("platforms.list " + request.getParentId());
            var start = firstIndex(request.getPageToken());
            page(platforms, request.getPageToken(), items -> ListPlatformsResponse.newBuilder()
                .addAllItems(items).setNextPageToken(next(start, platforms.size())).build(), observer);
        }
    }

    private final class Operations extends OperationServiceGrpc.OperationServiceImplBase {
        @Override
        public void get(GetOperationRequest request, StreamObserver<Operation> observer) {
            calls.add("operations.get " + request.getId());
            var op = operations.get(request.getId());
            if (op == null) {
                notFound(observer, request.getId());
                return;
            }
            var finished = op.hasFinishedAt() || holdOperations ? op : finish(op);
            operations.put(op.getId(), finished);
            observer.onNext(finished);
            observer.onCompleted();
        }
    }

    /** Rejects compute and operation calls without the token issued by the fake token service. */
    private static final class BearerCheck implements ServerInterceptor {
        @Override
        public <Q, A> ServerCall.Listener<Q> interceptCall(ServerCall<Q, A> call, Metadata headers, ServerCallHandler<Q, A> next) {
            if (!("Bearer " + ACCESS_TOKEN).equals(headers.get(AUTHORIZATION))) {
                call.close(Status.UNAUTHENTICATED.withDescription("missing or invalid bearer token"), new Metadata());
                return new ServerCall.Listener<>() {
                };
            }
            return next.startCall(call, headers);
        }
    }
}
