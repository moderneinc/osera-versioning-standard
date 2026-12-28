package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;

import java.util.List;

/** How the mirror and the patch index are configured for a consumer. */
public enum IndexLayout {
    /** One index serving the mirror's versions and the producer's. */
    MERGED,
    /** The mirror is the primary index, the patch index an extra. */
    PATCH_EXTRA,
    /** The patch index is the primary index, the mirror an extra. */
    PATCH_PRIMARY;

    public List<String> pipArguments(PythonVersioning versioning) {
        return switch (this) {
            case MERGED -> List.of("--index-url", versioning.patchIndex().mergedUrl());
            case PATCH_EXTRA -> List.of("--index-url", versioning.mirror().url(), "--extra-index-url", versioning.patchIndex().url());
            case PATCH_PRIMARY -> List.of("--index-url", versioning.patchIndex().url(), "--extra-index-url", versioning.mirror().url());
        };
    }

    /**
     * The same layout as {@code [[tool.uv.index]]} entries. uv consults the {@code default = true}
     * index last, as it does {@code --index-url} behind {@code --extra-index-url}.
     */
    public String uvIndexes(PythonVersioning versioning) {
        return switch (this) {
            case MERGED -> index("merged", versioning.patchIndex().mergedUrl(), true);
            case PATCH_EXTRA -> index("patch", versioning.patchIndex().url(), false) +
                                index("mirror", versioning.mirror().url(), true);
            case PATCH_PRIMARY -> index("mirror", versioning.mirror().url(), false) +
                                  index("patch", versioning.patchIndex().url(), true);
        };
    }

    /** The same layout as {@code [[tool.poetry.source]]} entries, all {@code primary}, which Poetry searches together. */
    public String poetrySources(PythonVersioning versioning) {
        return switch (this) {
            case MERGED -> source("merged", versioning.patchIndex().mergedUrl());
            case PATCH_EXTRA -> source("mirror", versioning.mirror().url()) + source("patch", versioning.patchIndex().url());
            case PATCH_PRIMARY -> source("patch", versioning.patchIndex().url()) + source("mirror", versioning.mirror().url());
        };
    }

    private static String source(String name, String url) {
        //language=TOML
        return """
          [[tool.poetry.source]]
          name = "%s"
          url = "%s"
          priority = "primary"
          """.formatted(name, url);
    }

    private static String index(String name, String url, boolean primary) {
        //language=TOML
        return """
          [[tool.uv.index]]
          name = "%s"
          url = "%s"
          %s
          """.formatted(name, url, primary ? "default = true\n" : "");
    }
}
