package org.finos.osera.python;

import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.Parser;
import org.openrewrite.PrintOutputCapture;
import org.openrewrite.Recipe;
import org.openrewrite.Result;
import org.openrewrite.SourceFile;
import org.openrewrite.internal.InMemoryLargeSourceSet;
import org.openrewrite.python.PyProjectTomlParser;
import org.openrewrite.toml.TomlParser;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs a remediation over a consumer project's files and hands back what they say afterwards.
 *
 * <p>Not a {@code RewriteTest}: the columns write different text, so a cell asserts what the result
 * resolves to.
 */
public final class PythonBuild {

    /** Where to keep what each column wrote; {@code -Dosera.tools.log=<dir>} turns it on. */
    private static final @Nullable String LOG = System.getProperty("osera.tools.log");

    private PythonBuild() {
    }

    /** @return every file, remediated where the recipe changed it */
    public static Map<String, String> remediate(Recipe recipe, Map<String, String> files) {
        // The default handler swallows what a recipe throws, so a crash would read as a refusal.
        ExecutionContext ctx = new InMemoryExecutionContext(t -> {
            throw t instanceof RuntimeException runtime ? runtime : new IllegalStateException(t);
        });
        Map<String, String> after = new LinkedHashMap<>(files);
        Map<String, String> warnings = new LinkedHashMap<>();
        Path project = null;
        try {
            // The pyproject parser reads uv.lock from beside it on disk, and the transitive recipe
            // declines a project whose marker has no resolved dependencies.
            project = Files.createTempDirectory("osera-python-build");
            List<SourceFile> sources = new ArrayList<>();
            for (Map.Entry<String, String> file : files.entrySet()) {
                Files.writeString(project.resolve(file.getKey()), file.getValue());
            }
            for (Map.Entry<String, String> file : files.entrySet()) {
                parserFor(file.getKey())
                  .parseInputs(List.of(Parser.Input.fromString(Path.of(file.getKey()), file.getValue())), project, ctx)
                  .forEach(sources::add);
            }
            for (Result result : recipe.run(new InMemoryLargeSourceSet(sources), ctx).getChangeset().getAllResults()) {
                SourceFile changed = result.getAfter();
                if (changed != null) {
                    String path = changed.getSourcePath().toString();
                    // A failed lock regeneration is reported as markup in the tree, which the
                    // default printer writes into the file; a consumer's file would not carry it.
                    after.put(path, changed.printAll(new PrintOutputCapture<>(0, PrintOutputCapture.MarkerPrinter.SANITIZED)));
                    if (!changed.printAll().equals(after.get(path))) {
                        warnings.put(path, changed.printAll());
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (project != null) {
                PythonProject.deleteRecursively(project);
            }
        }
        log(recipe, files, after, warnings);
        return after;
    }

    private static Parser parserFor(String path) {
        return switch (Path.of(path).getFileName().toString()) {
            // The pyproject parser attaches the resolution marker the recipes look for.
            case "pyproject.toml" -> PyProjectTomlParser.builder().build();
            default -> TomlParser.builder().build();
        };
    }

    private static void log(Recipe recipe, Map<String, String> before, Map<String, String> after,
                            Map<String, String> warnings) {
        if (LOG == null) {
            return;
        }
        StringBuilder entry = new StringBuilder(recipe.getDescriptor().getDisplayName())
          .append(' ').append(recipe.getInstanceNameSuffix()).append('\n');
        after.forEach((path, text) -> entry.append("\n--- ").append(path)
          .append(text.equals(before.get(path)) ? " (unchanged)" : "").append(" ---\n").append(text));
        warnings.forEach((path, marked) -> entry.append("\n--- ").append(path).append(" with OpenRewrite's markup ---\n").append(marked));
        try {
            Path directory = Files.createDirectories(Path.of(LOG));
            Files.writeString(Files.createTempFile(directory, "python", ".log"), entry.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
