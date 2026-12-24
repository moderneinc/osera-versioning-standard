package org.finos.osera.python;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MockPythonIndexTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    private static HttpResponse<byte[]> get(String url, String accept) throws Exception {
        return CLIENT.send(HttpRequest.newBuilder(URI.create(url)).header("Accept", accept).build(),
          HttpResponse.BodyHandlers.ofByteArray());
    }

    private static MockPythonIndex indexWithBackpatch() {
        MockPythonIndex index = new MockPythonIndex();
        index.publish("acme-logger", "1.4.1", List.of());
        index.publish("acme-logger", "1.4.1+osera.1", List.of());
        return index;
    }

    @Test
    void servesJsonToAClientThatAsksForIt() throws Exception {
        MockPythonIndex index = indexWithBackpatch();

        HttpResponse<byte[]> response = get(index.url() + "acme-logger/", "application/vnd.pypi.simple.v1+json");
        JsonNode project = JSON.readTree(response.body());

        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/vnd.pypi.simple.v1+json");
        assertThat(project.path("files").findValuesAsText("filename"))
          .containsExactly("acme_logger-1.4.1-py3-none-any.whl", "acme_logger-1.4.1+osera.1-py3-none-any.whl");
    }

    @Test
    void servesHtmlOtherwise() throws Exception {
        MockPythonIndex index = indexWithBackpatch();

        String html = new String(get(index.url() + "acme-logger/", "text/html").body());

        assertThat(html).contains(">acme_logger-1.4.1+osera.1-py3-none-any.whl</a>", "#sha256=");
    }

    @Test
    void encodesThePlusInFileUrlsAndServesTheHashedBytes() throws Exception {
        MockPythonIndex index = indexWithBackpatch();
        JsonNode file = JSON.readTree(get(index.url() + "acme-logger/", "application/vnd.pypi.simple.v1+json").body())
          .path("files").get(1);

        HttpResponse<byte[]> wheel = get(file.path("url").asText(), "*/*");

        assertThat(file.path("url").asText()).endsWith("/files/acme_logger-1.4.1%2Bosera.1-py3-none-any.whl");
        assertThat(wheel.statusCode()).isEqualTo(200);
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(wheel.body())))
          .isEqualTo(file.path("hashes").path("sha256").asText());
    }

    @Test
    void findsAProjectByItsNormalizedName() throws Exception {
        MockPythonIndex index = new MockPythonIndex();
        index.publish("Acme_Logger", "1.4.1", List.of());

        assertThat(get(index.url() + "acme-logger/", "text/html").statusCode()).isEqualTo(200);
    }

    @Test
    void servesTheUnderlaysVersionsOnlyOnItsMergedUrl() throws Exception {
        MockPythonIndex mirror = new MockPythonIndex();
        mirror.publish("acme-logger", "1.4.1", List.of());
        MockPythonIndex patchIndex = new MockPythonIndex(mirror);
        patchIndex.publish("acme-logger", "1.4.1+osera.1", List.of());

        JsonNode merged = JSON.readTree(get(patchIndex.mergedUrl() + "acme-logger/", "application/vnd.pypi.simple.v1+json").body());
        JsonNode own = JSON.readTree(get(patchIndex.url() + "acme-logger/", "application/vnd.pypi.simple.v1+json").body());

        assertThat(merged.path("files").findValuesAsText("filename"))
          .containsExactly("acme_logger-1.4.1-py3-none-any.whl", "acme_logger-1.4.1+osera.1-py3-none-any.whl");
        assertThat(merged.path("files").get(0).path("url").asText()).startsWith(mirror.url().replace("simple/", ""));
        assertThat(own.path("files").findValuesAsText("filename")).containsExactly("acme_logger-1.4.1+osera.1-py3-none-any.whl");
    }

    @Test
    void datesEachFileWithItsUploadTime() throws Exception {
        MockPythonIndex index = new MockPythonIndex();
        Instant justNow = Instant.parse("2026-11-24T09:30:00Z");
        index.publish("acme-logger", "1.4.1", List.of());
        index.publish("acme-logger", Release.of("1.4.1+osera.1").uploaded(justNow));

        JsonNode project = JSON.readTree(get(index.url() + "acme-logger/", "application/vnd.pypi.simple.v1+json").body());

        assertThat(project.path("meta").path("api-version").asText()).isEqualTo("1.1");
        assertThat(project.path("files").findValuesAsText("upload-time"))
          .containsExactly("2020-01-01T00:00:00Z", "2026-11-24T09:30:00Z");
    }

    @Test
    void servesEveryFileOfAReleaseWithThePythonsItSupports() throws Exception {
        MockPythonIndex index = new MockPythonIndex();
        index.publish("acme-logger", Release.of("1.4.1").onPython(">=3.8,<4").withWheels("cp313-none-any", "cp314-none-any").withSourcePackage());

        JsonNode files = JSON.readTree(get(index.url() + "acme-logger/", "application/vnd.pypi.simple.v1+json").body()).path("files");
        String html = new String(get(index.url() + "acme-logger/", "text/html").body());

        assertThat(files.findValuesAsText("filename"))
          .containsExactly("acme_logger-1.4.1-cp313-none-any.whl", "acme_logger-1.4.1-cp314-none-any.whl", "acme_logger-1.4.1.tar.gz");
        assertThat(files.findValuesAsText("requires-python")).containsExactly(">=3.8,<4", ">=3.8,<4", ">=3.8,<4");
        assertThat(html).contains("data-requires-python=\"&gt;=3.8,&lt;4\"");
    }

    @Test
    void holdsNothingItWasNotGiven() throws Exception {
        assertThat(get(new MockPythonIndex().url() + "requests/", "text/html").statusCode()).isEqualTo(404);
    }
}
