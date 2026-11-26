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

    @Test
    void keepsTheLocalLabelInTheFileName() {
        assertThat(Wheel.filename("acme-logger", "1.4.1+osera.1")).isEqualTo("acme_logger-1.4.1+osera.1-py3-none-any.whl");
    }

    @Test
    void declaresItsRequirementsInMetadata() throws IOException {
        Map<String, byte[]> entries = entries(Wheel.of("acme-wrapper", "2.0", List.of("acme-logger==1.4.1")));

        assertThat(new String(entries.get("acme_wrapper-2.0.dist-info/METADATA"), UTF_8))
          .contains("Name: acme-wrapper\n", "Version: 2.0\n", "Requires-Dist: acme-logger==1.4.1\n");
    }

    @Test
    void recordsEveryOtherFileWithItsHash() throws Exception {
        Map<String, byte[]> entries = entries(Wheel.of("acme-logger", "1.4.1+osera.1", List.of()));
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
        assertThat(Wheel.of("acme-logger", "1.4.1", List.of())).isEqualTo(Wheel.of("acme-logger", "1.4.1", List.of()));
    }
}
