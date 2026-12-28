package org.finos.osera.python;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * A source package every tool here can build offline: its build backend is inside it and requires
 * nothing, so no tool goes looking for setuptools on an index that does not hold it.
 */
final class SourcePackage {

    //language=Python
    private static final String BACKEND = """
      import os, zipfile

      WHEEL = 'Wheel-Version: 1.0\\nGenerator: osera-tck\\nRoot-Is-Purelib: true\\nTag: py3-none-any\\n'

      def _metadata():
          with open('PKG-INFO') as f:
              return f.read()

      def _stem():
          fields = dict(line.split(': ', 1) for line in _metadata().splitlines() if ': ' in line)
          return fields['Name'].replace('-', '_') + '-' + fields['Version']

      def build_wheel(directory, config_settings=None, metadata_directory=None):
          info = _stem() + '.dist-info'
          filename = _stem() + '-py3-none-any.whl'
          with zipfile.ZipFile(os.path.join(directory, filename), 'w') as wheel:
              wheel.writestr(info + '/METADATA', _metadata())
              wheel.writestr(info + '/WHEEL', WHEEL)
              wheel.writestr(info + '/RECORD', ''.join(
                  info + '/' + name + ',,\\n' for name in ('METADATA', 'WHEEL', 'RECORD')))
          return filename

      def build_sdist(directory, config_settings=None):
          raise NotImplementedError
      """;

    private SourcePackage() {
    }

    static String filename(String name, String version) {
        return "%s-%s.tar.gz".formatted(Wheel.distribution(name), version);
    }

    static byte[] of(String name, Release release) {
        String root = Wheel.distribution(name) + "-" + release.version() + "/";
        Map<String, String> files = new LinkedHashMap<>();
        files.put("PKG-INFO", release.metadata(name));
        //language=TOML
        files.put("pyproject.toml", """
          [build-system]
          requires = []
          build-backend = "backend"
          backend-path = ["."]
          """);
        files.put("backend.py", BACKEND);

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new GZIPOutputStream(bytes))) {
            for (Map.Entry<String, String> file : files.entrySet()) {
                byte[] content = file.getValue().getBytes(UTF_8);
                TarArchiveEntry entry = new TarArchiveEntry(root + file.getKey());
                // A fixed timestamp keeps a republished package's sha256 the same.
                entry.setModTime(315532800000L);
                entry.setSize(content.length);
                tar.putArchiveEntry(entry);
                tar.write(content);
                tar.closeArchiveEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}
