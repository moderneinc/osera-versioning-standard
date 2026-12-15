package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.PythonTools.Resolver;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.finos.osera.python.IndexLayout.MERGED;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

record PythonProjectTest(PythonVersioning versioning) {

    @ParameterizedTest
    @EnumSource(value = Resolver.class, names = {"UV", "POETRY"})
    void readsEveryVersionOfASplitLock(Resolver tool) {
        assumeTrue(PythonTools.isUsable(tool), tool + " is not installed");
        int python = PythonTools.pythonMinor();
        String pkg = versioning.freshPackage();
        String declared = Consumer.PIN_PER_PYTHON.publishAndDeclare(versioning, pkg, python);

        try (PythonProject project = PythonProject.locking(tool, versioning, MERGED, declared, ">=3." + (python - 1))) {
            assertThat(project.lockEvery(pkg)).containsExactlyInAnyOrder("1.4.1", "1.5.0");
            assertThatThrownBy(() -> project.locked(pkg)).hasMessageContaining("more than once");
        }
    }
}
