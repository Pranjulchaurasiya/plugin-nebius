# Kestra Nebius Plugin

## What

- Provides Kestra tasks and a trigger under `io.kestra.plugin.nebius` for **Nebius AI Cloud**.
- Sub-packages:
  - `instances`: `Create`, `Get`, `List`, `Start`, `Stop`, `Delete`, `Trigger`
  - `volumes`: `Create`, `List`, `Delete` (block disks and shared filesystems)
  - `gpu`: `List` (platforms and presets)

## Why

- Lets workflows create GPU instances for a job, wait for them, and delete them afterwards, manage disks and shared filesystems, and react to instance state changes.

## How

### Architecture

Single-module plugin. Nebius has a gRPC-only public API, so Java stubs are generated at build time from the vendored `.proto` files in `src/main/proto` (see its `README.md` for sources and commits) with the `com.google.protobuf` Gradle plugin.

### Key Plugin Classes

- `io.kestra.plugin.nebius.AbstractNebiusTask`: connection properties (`serviceAccountId`, `publicKeyId`, `privateKey`, `apiDomain`) and the client factory.
- `io.kestra.plugin.nebius.AbstractNebiusOperationTask`: waiting, polling, kill handling and cleanup of failed creations.
- `io.kestra.plugin.nebius.AbstractNebiusAction` and `AbstractNebiusList`: bases for the start/stop/delete tasks and for the list tasks (`fetchType`).
- `io.kestra.plugin.nebius.NebiusClient`: gRPC channels, endpoint resolution, error mapping, pagination and operation polling.
- `io.kestra.plugin.nebius.auth.ServiceAccountJwt` and `TokenProvider`: sign the service account JWT and exchange it for an IAM token.
- `io.kestra.plugin.nebius.instances.Trigger`: polling trigger with its state in the namespace KV store.

### Project Structure

```
plugin-nebius/
├── src/main/java/io/kestra/plugin/nebius/
├── src/main/proto/            # vendored Nebius and protovalidate protos
├── src/main/resources/{doc,icons,metadata}/
├── src/test/java/io/kestra/plugin/nebius/
├── build.gradle
└── README.md
```

### Important Commands

Tests run offline against `FakeNebiusServer`, a local gRPC server implementing the token, compute and operation services.

```bash
./gradlew lintPluginDocs check --console=plain
```

`check` also runs `verifyShadedGrpcProviders`, which loads the packaged jar to catch lost gRPC service entries that the unshaded test classpath hides.

## Local rules

- Keep `privateKey` annotated with `@ToString.Exclude`, `@EqualsAndHashCode.Exclude` and `@PluginProperty(secret = true)`.
- Only `*.nebius.cloud` API domains are allowed unless an operator sets `allowCustomApiDomain` in the plugin configuration.
- `Trigger` cannot extend `AbstractNebiusTask`: keep its connection properties identical, with the texts from `ConnectionDocs`.
- Declare dynamic properties as `Property<T>`, render them with `runContext.render(...)`, and keep `lintPluginDocs` passing.

## References

- https://kestra.io/docs/plugin-developer-guide
- https://kestra.io/docs/plugin-developer-guide/contribution-guidelines
- https://github.com/nebius/api

## Agents

This is a Kestra plugin repository. Use the `kestra-plugins:developer` agent for coding tasks.
