package io.kestra.plugin.nebius;

import ai.nebius.pub.compute.v1.GetInstanceRequest;
import ai.nebius.pub.compute.v1.InstanceServiceGrpc;
import ai.nebius.pub.compute.v1.InstanceStatus;
import io.grpc.Status;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.kestra.plugin.nebius.auth.ServiceAccountJwt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NebiusClientTest {
    private FakeNebiusServer server;
    private NebiusClient client;

    @BeforeEach
    void setUp() throws Exception {
        server = new FakeNebiusServer();
        client = new NebiusClient(server.apiDomain(), true,
            new ServiceAccountJwt(TestKeys.SERVICE_ACCOUNT_ID, TestKeys.PUBLIC_KEY_ID, TestKeys.pkcs8Pem()));
    }

    @AfterEach
    void tearDown() {
        client.close();
        server.close();
    }

    @Test
    void resolvesServiceEndpointsFromApiDomain() {
        var defaults = NebiusClient.Endpoints.resolve(null, false);
        assertThat(defaults.compute(), is("compute.api.nebius.cloud:443"));
        assertThat(defaults.tokens(), is("tokens.iam.api.nebius.cloud:443"));
        assertThat(defaults.plaintext(), is(false));

        var custom = NebiusClient.Endpoints.resolve("127.0.0.1:9090", true);
        assertThat(custom.compute(), is("127.0.0.1:9090"));
        assertThat(custom.tokens(), is("127.0.0.1:9090"));
        assertThat(custom.plaintext(), is(true));
    }

    @Test
    void rejectsNonNebiusDomainsUnlessAllowedByOperator() {
        // Credentials are sent to the token endpoint, so flows cannot point them elsewhere
        assertThrows(IllegalArgumentException.class, () -> NebiusClient.Endpoints.resolve("evil.example.com", false));
        assertThrows(IllegalArgumentException.class, () -> NebiusClient.Endpoints.resolve("nebius.cloud.evil.com:443", false));
        assertThrows(IllegalArgumentException.class, () -> NebiusClient.Endpoints.resolve("user@api.nebius.cloud", false));
        assertThrows(IllegalArgumentException.class, () -> NebiusClient.Endpoints.resolve("api.nebius.cloud/path", false));
        assertThat(NebiusClient.Endpoints.resolve("api.eu.nebius.cloud", false).compute(), is("compute.api.eu.nebius.cloud:443"));
    }

    @Test
    void exchangesTokenOnceAndPaginatesLists() {
        for (var i = 1; i <= 5; i++) {
            server.instances.put("computeinstance-" + i, FakeNebiusServer.instance("computeinstance-" + i, "vm-" + i, InstanceStatus.InstanceState.RUNNING));
        }

        var instances = client.listInstances("project-test");

        assertThat(instances, hasSize(5));
        assertThat(server.calls.stream().filter(c -> c.startsWith("instances.list")).count(), is(3L));
        assertThat(instances.getFirst().getIp(), is("203.0.113.10"));
        assertThat(instances.getFirst().getPrivateIp(), is("10.0.0.5"));

        client.getInstance("computeinstance-1");
        assertThat(server.tokenExchanges.get(), is(1));
        assertThat(server.subjectTokens.getFirst().split("\\."), arrayWithSize(3));
    }

    @Test
    void mapsNotFoundAndFailedOperations() {
        var notFound = assertThrows(NebiusApiException.class, () -> client.getInstance("computeinstance-missing"));
        assertTrue(notFound.isNotFound());
        assertThat(notFound.getMessage(), containsString("Check the resource or project ID"));
        assertTrue(client.findInstance("computeinstance-missing").isEmpty());

        server.instances.put("computeinstance-1", FakeNebiusServer.instance("computeinstance-1", "vm", InstanceStatus.InstanceState.RUNNING));
        server.failNextOperation = Status.Code.FAILED_PRECONDITION;
        var operation = client.stopInstance("computeinstance-1");
        var failed = assertThrows(NebiusApiException.class,
            () -> client.awaitOperation(operation, Duration.ofSeconds(10), Duration.ofMillis(10), () -> false));
        assertThat(failed.getCode(), is(Status.Code.FAILED_PRECONDITION));
        assertThat(failed.getMessage(), containsString("simulated failure"));
    }

    @Test
    void stopsWaitingWhenKilledOrTimedOut() {
        server.instances.put("computeinstance-1", FakeNebiusServer.instance("computeinstance-1", "vm", InstanceStatus.InstanceState.RUNNING));
        var operation = client.startInstance("computeinstance-1");

        var killed = assertThrows(IllegalStateException.class,
            () -> client.awaitOperation(operation, Duration.ofSeconds(10), Duration.ofMillis(10), () -> true));
        assertThat(killed.getMessage(), containsString("killed"));

        var timedOut = assertThrows(IllegalStateException.class,
            () -> client.awaitOperation(operation, Duration.ZERO, Duration.ofMillis(10), () -> false));
        assertThat(timedOut.getMessage(), containsString("Timed out"));
    }

    @Test
    void reportsMissingCredentialsClearly() {
        // A call without the bearer token is rejected by the server's auth check
        var channel = NettyChannelBuilder.forTarget(server.apiDomain()).usePlaintext().build();
        try {
            var stub = InstanceServiceGrpc.newBlockingStub(channel);
            var error = assertThrows(NebiusApiException.class, () -> NebiusClient.call("get instance x",
                () -> stub.get(GetInstanceRequest.newBuilder().setId("x").build())));
            assertThat(error.getCode(), is(Status.Code.UNAUTHENTICATED));
            assertThat(error.getMessage(), containsString("Check the service account credentials"));
        } finally {
            channel.shutdownNow();
        }
    }
}
