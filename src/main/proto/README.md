# Vendored protobuf definitions

The plugin calls the Nebius AI Cloud gRPC API. Nebius publishes no Java SDK, so the Java
stubs are generated at build time from these files (see the `protobuf` block in `build.gradle`).

| Path | Source | License |
|------|--------|---------|
| `nebius/**` | https://github.com/nebius/api at `0eb7a3c41d52b08272ad136a83d7b7b5c380ce13` | MIT (`nebius/LICENSE`) |
| `buf/validate/validate.proto` | https://github.com/bufbuild/protovalidate at `v1.3.0` (`proto/protovalidate`) | Apache-2.0 |

Only the files needed for compute instances, disks, filesystems, platforms, operations and IAM
token exchange are copied. `google/rpc/status.proto` comes from the `proto-google-common-protos`
dependency. `build.gradle` copies `nebius/LICENSE` into the jar. Do not edit these files: copy a newer version from upstream instead.
