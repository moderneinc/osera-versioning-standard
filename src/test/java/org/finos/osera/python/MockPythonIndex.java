package org.finos.osera.python;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okio.Buffer;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * A package index serving the simple repository API: PEP 691 JSON to a client that asks for it,
 * PEP 503 HTML otherwise. It holds only what was published to it; there is no PyPI behind it.
 *
 * <p>An index built over an underlay also serves, at {@link #mergedUrl()}, the underlay's versions
 * beside its own: one index holding both, without a third server.
 */
public final class MockPythonIndex {

    private static final String JSON_TYPE = "application/vnd.pypi.simple.v1+json";

    private final Map<String, Map<String, List<File>>> versions = new ConcurrentHashMap<>();
    private final Map<String, File> files = new ConcurrentHashMap<>();
    private final MockWebServer server = new MockWebServer();
    private final @Nullable MockPythonIndex underlay;

    public MockPythonIndex() {
        this(null);
    }

    public MockPythonIndex(@Nullable MockPythonIndex underlay) {
        this.underlay = underlay;
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                String accept = request.getHeaders().get("Accept");
                return MockPythonIndex.this.dispatch(URI.create(request.getTarget()).getPath(),
                  accept != null && accept.contains(JSON_TYPE));
            }
        });
        try {
            server.start();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String normalize(String name) {
        return name.toLowerCase().replaceAll("[-_.]+", "-");
    }

    /** The simple API root. Literal IPv4, because {@code localhost} resolves to {@code ::1} first here. */
    public String url() {
        return root() + "simple/";
    }

    /** This index's versions and its underlay's, on one URL. */
    public String mergedUrl() {
        return root() + "merged/simple/";
    }

    /** Publishes a version dated long enough ago that no publish-age gate holds it back. */
    public void publish(String name, String version, List<String> requiresDist) {
        publish(name, Release.of(version).requiring(requiresDist));
    }

    public void publish(String name, String version, List<String> requiresDist, Instant uploadedAt) {
        publish(name, Release.of(version).requiring(requiresDist).uploaded(uploadedAt));
    }

    public void publish(String name, Release release) {
        String project = normalize(name);
        List<File> published = new ArrayList<>();
        for (String tag : release.wheelTags()) {
            published.add(new File(Wheel.filename(project, release.version(), tag), Wheel.of(project, release, tag),
              release.requiresPython(), release.uploadedAt()));
        }
        if (release.sourcePackage()) {
            published.add(new File(SourcePackage.filename(project, release.version()), SourcePackage.of(project, release),
              release.requiresPython(), release.uploadedAt()));
        }
        published.forEach(file -> files.put(file.name(), file));
        versions.computeIfAbsent(project, n -> new ConcurrentHashMap<>()).put(release.version(), published);
    }

    public Set<String> published(String name) {
        return Set.copyOf(versions.getOrDefault(normalize(name), Map.of()).keySet());
    }

    private String root() {
        return server.url("/").toString().replace("://localhost:", "://127.0.0.1:");
    }

    private MockResponse dispatch(String path, boolean json) {
        boolean merged = path.startsWith("/merged/simple/");
        if (merged || path.startsWith("/simple/")) {
            String project = path.substring(path.indexOf("/simple/") + "/simple/".length()).replaceAll("/$", "");
            Map<String, List<Link>> links = links(project, merged);
            if (links.isEmpty()) {
                return new MockResponse.Builder().code(404).build();
            }
            return json ? response(JSON_TYPE, projectJson(project, links)) : response("text/html", projectHtml(links));
        }
        if (path.startsWith("/files/")) {
            File file = files.get(path.substring("/files/".length()));
            if (file != null) {
                return new MockResponse.Builder()
                  .setHeader("Content-Type", "application/octet-stream")
                  .body(new Buffer().write(file.content()))
                  .build();
            }
        }
        return new MockResponse.Builder().code(404).build();
    }

    private record File(String name, byte[] content, @Nullable String requiresPython, Instant uploadedAt) {
    }

    private record Link(File file, String url) {

        String sha256() {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file.content()));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private Map<String, List<Link>> links(String project, boolean merged) {
        Map<String, List<Link>> links = new TreeMap<>(Pep440Order.INSTANCE);
        if (merged && underlay != null) {
            links.putAll(underlay.links(project, false));
        }
        versions.getOrDefault(project, Map.of()).forEach((version, published) -> links.put(version, published.stream()
          .map(file -> new Link(file, root() + "files/" + URLEncoder.encode(file.name(), UTF_8)))
          .toList()));
        return links;
    }

    /** API version 1.1, because PEP 700's {@code upload-time} is what publish-age gates read. */
    private static String projectJson(String project, Map<String, List<Link>> links) {
        String files = links.values().stream()
          .flatMap(List::stream)
          .map(link -> """
            {"filename": "%s", "url": "%s", "hashes": {"sha256": "%s"}, "size": %d, "upload-time": "%s"%s}"""
            .formatted(link.file().name(), link.url(), link.sha256(), link.file().content().length, link.file().uploadedAt(),
              link.file().requiresPython() == null ? "" : ", \"requires-python\": \"" + link.file().requiresPython() + '"'))
          .collect(Collectors.joining(",\n"));
        String versionList = links.keySet().stream().map(version -> '"' + version + '"').collect(Collectors.joining(", "));
        //language=JSON
        return """
          {"meta": {"api-version": "1.1"}, "name": "%s", "versions": [%s], "files": [%s]}
          """.formatted(project, versionList, files);
    }

    private static String projectHtml(Map<String, List<Link>> links) {
        String anchors = links.values().stream()
          .flatMap(List::stream)
          .map(link -> "<a href=\"%s#sha256=%s\"%s>%s</a><br/>".formatted(link.url(), link.sha256(),
            link.file().requiresPython() == null ? "" :
              " data-requires-python=\"" + link.file().requiresPython().replace("<", "&lt;").replace(">", "&gt;") + '"',
            link.file().name()))
          .collect(Collectors.joining("\n"));
        //language=HTML
        return """
          <!DOCTYPE html>
          <html><head><meta name="pypi:repository-version" content="1.0"></head><body>
          %s
          </body></html>
          """.formatted(anchors);
    }

    private static MockResponse response(String contentType, String body) {
        return new MockResponse.Builder()
          .setHeader("Content-Type", contentType)
          .body(new Buffer().write(body.getBytes(UTF_8)))
          .build();
    }
}
