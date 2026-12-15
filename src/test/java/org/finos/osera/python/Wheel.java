package org.finos.osera.python;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * A wheel of pure Python, whatever its tag says. What is measured is which version a resolver picks,
 * so the archive holds metadata and an empty module, nothing that runs.
 */
public final class Wheel {

    private Wheel() {
    }

    /** PEP 427's file name. The local label stays in it, {@code +} and all. */
    public static String filename(String name, String version, String tag) {
        return "%s-%s-%s.whl".formatted(distribution(name), version, tag);
    }

    public static byte[] of(String name, Release release, String tag) {
        String distribution = distribution(name);
        String info = distribution + "-" + release.version() + ".dist-info";

        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put(distribution + "/__init__.py", new byte[0]);
        files.put(info + "/METADATA", release.metadata(name).getBytes(UTF_8));
        files.put(info + "/WHEEL", "Wheel-Version: 1.0\nGenerator: osera-tck\nRoot-Is-Purelib: true\nTag: %s\n".formatted(tag).getBytes(UTF_8));

        StringBuilder record = new StringBuilder();
        files.forEach((path, content) -> record.append("%s,sha256=%s,%d\n".formatted(path, recordHash(content), content.length)));
        record.append(info).append("/RECORD,,\n");
        files.put(info + "/RECORD", record.toString().getBytes(UTF_8));

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                ZipEntry entry = new ZipEntry(file.getKey());
                // A fixed timestamp keeps a republished wheel's sha256 the same.
                entry.setTime(315532800000L);
                zip.putNextEntry(entry);
                zip.write(file.getValue());
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** The project name as a wheel spells it: PEP 503 normalized, then {@code -} as {@code _}. */
    static String distribution(String name) {
        return MockPythonIndex.normalize(name).replace('-', '_');
    }

    private static String recordHash(byte[] content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
