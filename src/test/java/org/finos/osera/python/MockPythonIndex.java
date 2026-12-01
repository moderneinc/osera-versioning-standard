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
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    private static final Instant LONG_AGO = Instant.parse("2020-01-01T00:00:00Z");

    private final Map<String, Set<String>> versions = new ConcurrentHashMap<>();
    private final Map<String, List<String>> requires = new ConcurrentHashMap<>();
    private final Map<String, byte[]> wheels = new ConcurrentHashMap<>();
    private final Map<String, Instant> uploaded = new ConcurrentHashMap<>();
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
        publish(name, version, requiresDist, LONG_AGO);
    }

    public void publish(String name, String version, List<String> requiresDist, Instant uploadedAt) {
        String project = normalize(name);
        requires.put(project + "==" + version, List.copyOf(requiresDist));
        uploaded.put(project + "==" + version, uploadedAt);
        wheels.remove(project + "==" + version);
        versions.computeIfAbsent(project, n -> ConcurrentHashMap.newKeySet()).add(version);
    }

    public Set<String> published(String name) {
        return Set.copyOf(versions.getOrDefault(normalize(name), Set.of()));
    }

    private String root() {
        return server.url("/").toString().replace("://localhost:", "://127.0.0.1:");
    }

    private MockResponse dispatch(String path, boolean json) {
        boolean merged = path.startsWith("/merged/simple/");
        if (merged || path.startsWith("/simple/")) {
            String project = path.substring(path.indexOf("/simple/") + "/simple/".length()).replaceAll("/$", "");
            Map<String, Link> links = links(project, merged);
            if (links.isEmpty()) {
                return new MockResponse.Builder().code(404).build();
            }
            return json ? response(JSON_TYPE, projectJson(project, links)) : response("text/html", projectHtml(links));
        }
        if (path.startsWith("/files/")) {
            String filename = path.substring("/files/".length());
            for (Map.Entry<String, Set<String>> project : versions.entrySet()) {
                for (String version : project.getValue()) {
                    if (Wheel.filename(project.getKey(), version).equals(filename)) {
                        return new MockResponse.Builder()
                          .setHeader("Content-Type", "application/octet-stream")
                          .body(new Buffer().write(wheel(project.getKey(), version)))
                          .build();
                    }
                }
            }
        }
        return new MockResponse.Builder().code(404).build();
    }

    private record Link(String filename, String url, String sha256, int size, Instant uploadTime) {
    }

    private Map<String, Link> links(String project, boolean merged) {
        Map<String, Link> links = new LinkedHashMap<>();
        if (merged && underlay != null) {
            links.putAll(underlay.links(project, false));
        }
        for (String version : versions.getOrDefault(project, Set.of())) {
            links.put(version, new Link(Wheel.filename(project, version), fileUrl(project, version), sha256(project, version),
              wheel(project, version).length, uploaded.getOrDefault(project + "==" + version, LONG_AGO)));
        }
        Map<String, Link> sorted = new LinkedHashMap<>();
        links.keySet().stream().sorted(Pep440Order.INSTANCE).forEach(version -> sorted.put(version, links.get(version)));
        return sorted;
    }

    /** API version 1.1, because PEP 700's {@code upload-time} is what publish-age gates read. */
    private String projectJson(String project, Map<String, Link> links) {
        String files = links.values().stream()
          .map(link -> """
            {"filename": "%s", "url": "%s", "hashes": {"sha256": "%s"}, "size": %d, "upload-time": "%s"}"""
            .formatted(link.filename(), link.url(), link.sha256(), link.size(), link.uploadTime()))
          .collect(Collectors.joining(",\n"));
        String versionList = links.keySet().stream().map(version -> '"' + version + '"').collect(Collectors.joining(", "));
        //language=JSON
        return """
          {"meta": {"api-version": "1.1"}, "name": "%s", "versions": [%s], "files": [%s]}
          """.formatted(project, versionList, files);
    }

    private String projectHtml(Map<String, Link> links) {
        String anchors = links.values().stream()
          .map(link -> "<a href=\"%s#sha256=%s\">%s</a><br/>".formatted(link.url(), link.sha256(), link.filename()))
          .collect(Collectors.joining("\n"));
        //language=HTML
        return """
          <!DOCTYPE html>
          <html><head><meta name="pypi:repository-version" content="1.0"></head><body>
          %s
          </body></html>
          """.formatted(anchors);
    }

    private String fileUrl(String project, String version) {
        return root() + "files/" + URLEncoder.encode(Wheel.filename(project, version), UTF_8);
    }

    private byte[] wheel(String project, String version) {
        return wheels.computeIfAbsent(project + "==" + version,
          key -> Wheel.of(project, version, requires.getOrDefault(key, List.of())));
    }

    private String sha256(String project, String version) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(wheel(project, version)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MockResponse response(String contentType, String body) {
        return new MockResponse.Builder()
          .setHeader("Content-Type", contentType)
          .body(new Buffer().write(body.getBytes(UTF_8)))
          .build();
    }
}
