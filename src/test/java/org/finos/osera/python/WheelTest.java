package org.finos.osera.python;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

class WheelTest {

    private static Map<String, byte[]> entries(byte[] wheel) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(wheel))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                entries.put(entry.getName(), zip.readAllBytes());
            }
        }
        return entries;
    }

    private static byte[] wheel(String name, Release release) {
        return Wheel.of(name, release, release.wheelTags().getFirst());
    }

    @Test
    void keepsTheLocalLabelInTheFileName() {
        assertThat(Wheel.filename("acme-logger", "1.4.1+osera.1", "py3-none-any")).isEqualTo("acme_logger-1.4.1+osera.1-py3-none-any.whl");
    }

    @Test
    void declaresItsRequirementsInMetadata() throws IOException {
        Map<String, byte[]> entries = entries(wheel("acme-wrapper", Release.of("2.0").requiring(List.of("acme-logger==1.4.1"))));

        assertThat(new String(entries.get("acme_wrapper-2.0.dist-info/METADATA"), UTF_8))
          .contains("Name: acme-wrapper\n", "Version: 2.0\n", "Requires-Dist: acme-logger==1.4.1\n");
    }

    @Test
    void declaresThePythonsItSupports() throws IOException {
        Map<String, byte[]> entries = entries(wheel("acme-logger", Release.of("1.4.1").onPython(">=3.8").withWheels("cp313-none-any")));

        assertThat(new String(entries.get("acme_logger-1.4.1.dist-info/METADATA"), UTF_8)).contains("Requires-Python: >=3.8\n");
        assertThat(new String(entries.get("acme_logger-1.4.1.dist-info/WHEEL"), UTF_8)).contains("Tag: cp313-none-any\n");
    }

    @Test
    void recordsEveryOtherFileWithItsHash() throws Exception {
        Map<String, byte[]> entries = entries(wheel("acme-logger", Release.of("1.4.1+osera.1")));
        String record = new String(entries.get("acme_logger-1.4.1+osera.1.dist-info/RECORD"), UTF_8);

        assertThat(record.lines()).hasSize(entries.size());
        for (String line : record.lines().toList()) {
            String[] fields = line.split(",", -1);
            if (fields[0].endsWith("/RECORD")) {
                assertThat(fields[1]).isEmpty();
                continue;
            }
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(entries.get(fields[0]));
            assertThat(fields[1]).isEqualTo("sha256=" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest));
        }
    }

    @Test
    void isTheSameBytesWhenBuiltTwice() {
        assertThat(wheel("acme-logger", Release.of("1.4.1"))).isEqualTo(wheel("acme-logger", Release.of("1.4.1")));
    }
}
