# How to use the Nebius AI Cloud plugin

The Nebius plugin lets Kestra flows create and manage compute instances (including GPU instances), block disks and shared filesystems on [Nebius AI Cloud](https://nebius.com), list the GPU platforms and presets a project can use, and start a flow when instances enter a given state.

The plugin calls the Nebius gRPC API (`*.api.nebius.cloud:443`) directly.

## Authentication

Tasks and the trigger authenticate as a Nebius **service account** with an **authorized key**:

- `serviceAccountId`: ID of the service account, e.g. `serviceaccount-e00...`
- `publicKeyId`: ID of the authorized key, e.g. `publickey-e00...`
- `privateKey`: the PEM private key of that authorized key (PKCS#8 or PKCS#1)

Store the private key as a [Kestra secret](https://kestra.io/docs/concepts/secret). The plugin signs a short-lived JWT with it and exchanges it for an IAM access token, which it reuses until shortly before it expires.

To avoid repeating the credentials on every task, set them once with [plugin defaults](https://kestra.io/docs/workflow-components/plugin-defaults):

```yaml
pluginDefaults:
  - type: io.kestra.plugin.nebius
    values:
      serviceAccountId: "{{ secret('NEBIUS_SA_ID') }}"
      publicKeyId: "{{ secret('NEBIUS_KEY_ID') }}"
      privateKey: "{{ secret('NEBIUS_PRIVATE_KEY') }}"
```

`apiDomain` defaults to `api.nebius.cloud:443`. Only `nebius.cloud` domains are accepted. To point the plugin at a mock or proxy endpoint, an operator can lift this check by setting `allowCustomApiDomain: true` under `kestra.plugins.configurations` in the Kestra configuration, with one entry per task or trigger type. Flows cannot set it.

```yaml
kestra:
  plugins:
    configurations:
      - type: io.kestra.plugin.nebius.instances.Create
        values:
          allowCustomApiDomain: true
```

## Tasks

### Instances (`io.kestra.plugin.nebius.instances`)

- `Create` creates an instance with a boot disk and one network interface.
  - Required: `projectId`, `name`, `platform`, `preset`, `subnetId`, and exactly one of `bootDiskImageFamily` (a new managed boot disk) or `bootDiskId` (an existing disk).
  - Optional: `bootDiskSizeGibibytes` (default 100), `bootDiskType` (default `NETWORK_SSD`), `publicIp` (default `true`), `cloudInitUserData`, `labels`, `waitForStatus` (e.g. `RUNNING`), `pollInterval` (default `PT5S`, minimum `PT1S`), `waitTimeout` (default `PT15M`).
  - Outputs: `instanceId`, `name`, `status`, `ip`, `privateIp`, `operationId`.
- `Get` returns one instance by `instanceId`.
- `List` returns the instances of a `projectId` (see [List tasks](#list-tasks)).
- `Start`, `Stop` and `Delete` act on one `instanceId`. By default they wait for the operation to finish (`wait`, `waitTimeout`, `pollInterval`). Outputs: `operationId`, `done`.

### Volumes (`io.kestra.plugin.nebius.volumes`)

- `Create` creates a block disk (`kind: DISK`, the default) or a shared filesystem (`kind: FILESYSTEM`). Required: `projectId`, `name`, `sizeGibibytes`. Outputs: `volume`, `operationId`.
- `List` returns the disks or filesystems of a `projectId` (see [List tasks](#list-tasks)).
- `Delete` deletes one disk or filesystem by `volumeId` and `kind`. Outputs: `operationId`, `done`.

### GPU platforms (`io.kestra.plugin.nebius.gpu`)

- `List` returns the platforms of a `projectId` with their presets (vCPUs, memory, GPUs). Only GPU platforms are returned unless `gpuOnly: false`. Use the platform and preset names in `instances.Create`.

### List tasks

The three `List` tasks take a `fetchType`:

- `FETCH` (default) returns every item in `instances`, `volumes` or `platforms`.
- `FETCH_ONE` returns the first item in `instance`, `volume` or `platform`.
- `STORE` writes the items to an ION file in internal storage and returns its `uri`. Use it for projects with many items.
- `NONE` returns no item.

`size` is the number of items found, whatever the `fetchType`.

## Triggers

`io.kestra.plugin.nebius.instances.Trigger` lists the instances of `projectId` every `interval` (default `PT5M`) and starts an execution when instances enter `status` (e.g. `STOPPED`) since the previous poll.

- Required: `projectId`, `status`.
- Optional: `instanceIds` to only watch some instances, `interval`.
- Outputs: `{{ trigger.instances }}`, and `{{ trigger.ids }}` as a shortcut for their IDs.

The first poll only records the instances already in that state. The IDs seen are kept in the namespace KV store, so each instance fires once per entry into the state.

## Things to know

- Instances bill until they are stopped or deleted. Put an `instances.Delete` task in the flow's `finally` block with `instanceId: "{{ outputs.<create task id>.instanceId }}"` and `runIf: "{{ outputs.<create task id>.instanceId ?? false }}"`, so it is skipped when the create step failed.
- If `instances.Create` or `volumes.Create` fails after the resource was requested (operation error, timeout, `ERROR` state, killed execution), it requests its deletion and says so in the error message. If that deletion fails too, the error names the resource to delete manually.
