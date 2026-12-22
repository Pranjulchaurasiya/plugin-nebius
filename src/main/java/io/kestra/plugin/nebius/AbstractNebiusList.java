package io.kestra.plugin.nebius;

import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.common.FetchType;
import io.kestra.core.runners.RunContext;
import io.kestra.core.serializers.FileSerde;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.io.BufferedOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.util.List;

/** Base for tasks that list the resources of a project. */
@SuperBuilder
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Getter
@NoArgsConstructor
public abstract class AbstractNebiusList extends AbstractNebiusTask {
    @NotNull
    @PluginProperty(group = "main")
    @Schema(
        title = "Project ID",
        description = """
            ID of the Nebius project (parent) to list, e.g. `project-e00...`.
            """
    )
    private Property<String> projectId;

    @Builder.Default
    @PluginProperty(group = "processing")
    @Schema(
        title = "Fetch type",
        description = """
            How to return the items. `FETCH` (default) returns them all in the output, `FETCH_ONE` returns only the first,
            `STORE` writes them to an ION file in internal storage and returns its URI, and `NONE` returns only `size`.
            Use `STORE` for projects with many items.
            """
    )
    private Property<FetchType> fetchType = Property.ofValue(FetchType.FETCH);

    protected <T> Fetched<T> fetch(RunContext runContext, List<T> items) throws Exception {
        var rFetchType = runContext.render(this.fetchType).as(FetchType.class).orElse(FetchType.FETCH);
        return switch (rFetchType) {
            case FETCH -> new Fetched<>(items, null, null, items.size());
            case FETCH_ONE -> new Fetched<>(null, items.isEmpty() ? null : items.getFirst(), null, items.size());
            case STORE -> new Fetched<>(null, null, store(runContext, items), items.size());
            case NONE -> new Fetched<>(null, null, null, items.size());
        };
    }

    private static URI store(RunContext runContext, List<?> items) throws IOException {
        var tempFile = runContext.workingDir().createTempFile(".ion").toFile();
        try (var out = new BufferedOutputStream(new FileOutputStream(tempFile), FileSerde.BUFFER_SIZE)) {
            for (var item : items) {
                FileSerde.write(out, item);
            }
        }
        return runContext.storage().putFile(tempFile);
    }

    protected record Fetched<T>(List<T> items, T first, URI uri, Integer size) {
    }
}
