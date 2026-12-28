plugins {
    `java-library`
}

repositories {
    mavenCentral()
    maven {
        name = "codegenome"
        url = uri("https://artifacts.codegenomeproject.org/maven")
        credentials {
            username = providers.gradleProperty("codegenomeUsername").orNull ?: System.getenv("CODEGENOME_USERNAME")
            password = providers.gradleProperty("codegenomePassword").orNull ?: System.getenv("CODEGENOME_TOKEN")
        }
        content {
            includeGroupAndSubgroups("org.openrewrite")
            includeGroupAndSubgroups("io.moderne")
            includeVersionByRegex(".*", ".*", ".*-backpatch-.*")
        }
    }
}

// The matrix measures whatever OpenRewrite currently does, so a cached snapshot would silently
// report yesterday's answer.
configurations.all {
    resolutionStrategy.cacheDynamicVersionsFor(0, "seconds")
    resolutionStrategy.cacheChangingModulesFor(0, "seconds")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

dependencies {
    implementation(platform("org.openrewrite:rewrite-bom:latest.integration"))
    implementation("org.openrewrite:rewrite-core")
    implementation("org.openrewrite:rewrite-maven")
    implementation("org.openrewrite:rewrite-gradle")
    implementation("org.openrewrite:rewrite-groovy")
    implementation("org.openrewrite:rewrite-kotlin")
    implementation("org.openrewrite:rewrite-toml")
    implementation("org.openrewrite:rewrite-javascript")
    implementation("org.openrewrite:rewrite-python")
    implementation("org.openrewrite:rewrite-json")
    implementation("org.openrewrite:rewrite-properties")
    implementation("org.openrewrite:rewrite-yaml")
    implementation("org.openrewrite.recipe:rewrite-java-dependencies:latest.integration")

    testImplementation(platform("org.junit:junit-bom:latest.release"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.junit.jupiter:junit-jupiter-params")
    testImplementation("org.junit.platform:junit-platform-suite")
    testImplementation("org.openrewrite:rewrite-test")
    testImplementation("org.assertj:assertj-core:latest.release")
    testImplementation("org.jspecify:jspecify:latest.release")
    testImplementation("com.squareup.okhttp3:mockwebserver3:latest.release")
    testImplementation("com.squareup.okhttp3:okhttp-tls:latest.release")
    testImplementation("org.apache.commons:commons-compress:latest.release")
    // Real Gradle builds behind GradleTest's markers; the model compiles against gradleApi(), so we supply it too.
    testImplementation("org.openrewrite.gradle.tooling:model:latest.integration")
    testImplementation(gradleApi())
    // GroovyTemplate builds on JavaTemplate, which needs a JDK-specific parser at runtime.
    testRuntimeOnly("org.openrewrite:rewrite-java-25")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// Each ProviderVersioning implementation is a @Suite; a TCK run is that class. The IDE runs
// whatever is clicked through this task: a suite, or a test class on its own under the default
// scheme in junit-platform.properties. Unfiltered, it runs both, so prefer `tck` from the CLI.
tasks.test {
    useJUnitPlatform()
    maxHeapSize = "2g"
    ignoreFailures = true
}

val tck = tasks.register("tck") {
    description = "Runs the backpatch TCK once per provider versioning scheme"
    group = "verification"
}
tasks.check { dependsOn(tck) }

listOf(
    "providers.OseraMavenCentralCare",
    "providers.SemverV2BuildMetadata",
    "providers.npm.NextPatchPrerelease",
    "providers.python.LocalLabel",
    "providers.python.PostReleaseLocalLabel"
).forEach { scheme ->
    val name = scheme.substringAfterLast('.')
    val run = tasks.register<Test>("tck$name") {
        description = "Runs the backpatch TCK against $name"
        group = "verification"
        testClassesDirs = sourceSets.test.get().output.classesDirs
        classpath = sourceSets.test.get().runtimeClasspath
        useJUnitPlatform()
        maxHeapSize = "2g"
        filter.includeTestsMatching("org.finos.osera.$scheme")
        reports.html.outputLocation = layout.buildDirectory.dir("reports/tck/$name")
        reports.junitXml.outputLocation = layout.buildDirectory.dir("test-results/tck/$name")
        // Failures are the evaluation, not a broken build.
        ignoreFailures = true
    }
    tck { dependsOn(run) }
}

// The Gradle running the TCK also drives the tooling models behind GradleTest.
tasks.withType<Test>().configureEach {
    systemProperty("org.openrewrite.test.gradleVersion", gradle.gradleVersion)
}

// Renovate and Dependabot are not JVM tools and are not on Maven Central. They are installed by
// their own package managers under build/, and the cells that need them are skipped when the
// toolchain is absent rather than reported as a failed remediation.
val renovateVersion = "41.173.1"
val dependabotVersion = "0.394.0"
val renovateHome = layout.buildDirectory.dir("renovate")
val dependabotGems = layout.buildDirectory.dir("dependabot/gems")

// Node arrives through a version manager and Ruby through Homebrew, so neither is on the daemon's
// PATH. A login shell knows where they are; -Posera.<tool> overrides when it doesn't.
fun locate(command: String): String? =
    if (command.startsWith("/")) command.takeIf { File(it).canExecute() }
    else runCatching {
        val shell = System.getenv("SHELL") ?: "/bin/sh"
        val process = ProcessBuilder(shell, "-lc", "command -v $command").start()
        process.inputStream.bufferedReader().readText().trim().takeIf { process.waitFor() == 0 && it.isNotEmpty() }
    }.getOrNull()

fun tool(name: String, vararg candidates: String) = providers.gradleProperty("osera.$name")
    .orElse(providers.provider { candidates.firstNotNullOfOrNull(::locate) })

val node = tool("node", "node")
val npm = tool("npm", "npm")
val ruby = tool("ruby", "/usr/local/opt/ruby/bin/ruby", "/opt/homebrew/opt/ruby/bin/ruby", "ruby")
// Yarn Berry is reached through corepack: a Homebrew yarn on the PATH is Classic and shadows the
// shim. Classic is wanted too, for the resolutions key form it is reported to mis-parse.
val pnpm = tool("pnpm", "pnpm")
val yarn = tool("yarn", "yarn")
val corepack = tool("corepack", "corepack")
val python = tool("python", "python3")
val python27 = tool("python27", "python2.7")

val pipVersion = "26.3"
val uvVersion = "0.13.9"
val pipToolsVersion = "7.7.0"
val poetryVersion = "2.5.2"
val pythonVenv = layout.buildDirectory.dir("python/venv")
// A venv of its own, so that Poetry's dependencies cannot move the pinned pip the pip cells run.
val poetryVenv = layout.buildDirectory.dir("python/poetry")

fun output(vararg command: String): String? = runCatching {
    val process = ProcessBuilder(*command).redirectErrorStream(true).start()
    process.inputStream.bufferedReader().readText().takeIf { process.waitFor() == 0 }
}.getOrNull()

fun exitsZero(vararg command: String) = output(*command) != null

fun pythonIsUsable(path: String) = exitsZero(path, "-c", "import sys, ensurepip, venv; sys.exit(0 if sys.version_info >= (3, 10) else 1)")

fun python27IsUsable(path: String) = exitsZero(path, "-c", "import sys, pip; sys.exit(0 if sys.version_info[:2] == (2, 7) else 1)")

val usablePython27 = providers.provider { python27.orNull?.takeIf(::python27IsUsable) }

val checkPython27 = tasks.register("checkPython27") {
    description = "Warns when the Python 2.7 cells are going to be skipped"
    doLast {
        if (!usablePython27.isPresent) {
            logger.warn("No Python 2.7 with pip found, so the Python 2.7 cells are skipped. Point -Posera.python27 at one to run them.")
        }
    }
}

val installPythonTools = tasks.register<Exec>("installPythonTools") {
    description = "Installs the pip, uv, pip-compile and Poetry the Python cells resolve with, into venvs of their own"
    onlyIf { python.isPresent && pythonIsUsable(python.get()) }
    inputs.property("python", python.map { it + output(it, "--version") }.orElse(""))
    inputs.property("pip", pipVersion)
    inputs.property("uv", uvVersion)
    inputs.property("pipTools", pipToolsVersion)
    inputs.property("poetry", poetryVersion)
    outputs.dir(pythonVenv)
    outputs.dir(poetryVenv)
    val venv = pythonVenv.get().asFile.absolutePath
    val poetry = poetryVenv.get().asFile.absolutePath
    commandLine(
        "/bin/sh", "-c",
        "\"$1\" -m venv --clear \"$2\" && \"$2/bin/python\" -m pip install --quiet --disable-pip-version-check pip==$3 uv==$4 pip-tools==$5" +
            " && \"$1\" -m venv --clear \"$6\" && \"$6/bin/python\" -m pip install --quiet --disable-pip-version-check poetry==$7",
        "sh", python.getOrElse("python3"), venv, pipVersion, uvVersion, pipToolsVersion, poetry, poetryVersion
    )
}

val installRenovate = tasks.register<Exec>("installRenovate") {
    description = "Installs Renovate, one half of the remediation matrix that is not a recipe"
    onlyIf { npm.isPresent }
    outputs.dir(renovateHome)
    workingDir(renovateHome)
    doFirst {
        // Without a manifest of its own, npm walks up the tree, finds one that has nothing to do
        // with this, and reports itself up to date having installed nothing.
        val home = renovateHome.get().asFile
        home.mkdirs()
        home.resolve("package.json").writeText(
            """
            {
              "name": "osera-renovate",
              "private": true,
              "dependencies": { "renovate": "$renovateVersion" }
            }
            """.trimIndent()
        )
    }
    commandLine(npm.getOrElse("npm"), "install", "--silent", "--no-audit", "--no-fund")
}

// macOS ships Ruby 2.6 and Ubuntu 24.04 ships 3.2, both of which the Dependabot gems reject: they
// require 3.3. Testing only that a ruby exists lets the gem install fail the whole build rather
// than skipping the cells it feeds.
fun rubyIsUsable(path: String) = exitsZero(path, "-e", "exit(Gem::Version.new(RUBY_VERSION) >= Gem::Version.new('3.3') ? 0 : 1)")

val installDependabot = tasks.register<Exec>("installDependabot") {
    description = "Installs Dependabot's Maven, Gradle and npm gems, the other half"
    onlyIf { ruby.isPresent && rubyIsUsable(ruby.get()) }
    outputs.dir(dependabotGems)
    environment("GEM_HOME", dependabotGems.get().asFile.absolutePath)
    // The gem next to the chosen ruby, not whichever one is first on the path.
    commandLine(
        ruby.map { File(File(it).parentFile, "gem").path }.getOrElse("gem"),
        "install", "--no-document", "--silent",
        "dependabot-maven:$dependabotVersion", "dependabot-gradle:$dependabotVersion",
        "dependabot-npm_and_yarn:$dependabotVersion"
    )
}

tasks.withType<Test>().configureEach {
    // OpenRewrite resolves inside this JVM, and reads uv's settings ahead of the project's own indexes.
    setEnvironment(environment.filterKeys { !it.startsWith("UV_") })
    // npm's own resolution, and the npx that starts the recipe's RPC server, read config from the
    // file named here. MockNpmRegistry writes its URL into it once it has a port; the path has to
    // be fixed because the environment of a child process cannot be changed after the JVM starts.
    val npmrc = layout.buildDirectory.file("npm/osera.npmrc").get().asFile
    doFirst { npmrc.parentFile.mkdirs() }
    systemProperty("osera.npmrc", npmrc.absolutePath)
    environment("npm_config_userconfig", npmrc.absolutePath)
    dependsOn(installRenovate, installDependabot, installPythonTools, checkPython27)
    // Only a Python that passes the check above, so a venv left by an earlier run is not used.
    val venv = pythonVenv.get().asFile
    val pythonUsable = providers.provider { python.isPresent && pythonIsUsable(python.get()) }
    inputs.property("pythonUsable", pythonUsable)
    // It names the Python and its version, which the path of the venv does not.
    inputs.files(venv.resolve("pyvenv.cfg"))
    inputs.property("python27", usablePython27.map { it + output(it, "-m", "pip", "--version") }.orElse(""))
    doFirst {
        if (pythonUsable.get()) {
            systemProperty("osera.python.pip", venv.resolve("bin/pip").absolutePath)
            systemProperty("osera.python.uv", venv.resolve("bin/uv").absolutePath)
            systemProperty("osera.python.pip-compile", venv.resolve("bin/pip-compile").absolutePath)
            systemProperty("osera.python.poetry", poetryVenv.get().asFile.resolve("bin/poetry").absolutePath)
        }
        usablePython27.orNull?.let { systemProperty("osera.python27", it) }
    }
    systemProperty("osera.python.pip.version", pipVersion)
    systemProperty("osera.python.uv.version", uvVersion)
    systemProperty("osera.python.pip-compile.version", pipToolsVersion)
    systemProperty("osera.python.poetry.version", poetryVersion)
    systemProperty("osera.renovate", renovateHome.get().asFile.absolutePath)
    systemProperty("osera.dependabot", dependabotGems.get().asFile.absolutePath)
    // What each external tool decided, in its own words, next to the report that summarises it.
    systemProperty("osera.tools.log", layout.buildDirectory.dir("tool-logs").get().asFile.absolutePath)
    npm.orNull?.let { systemProperty("osera.npm", it) }
    pnpm.orNull?.let { systemProperty("osera.pnpm", it) }
    yarn.orNull?.let { systemProperty("osera.yarn", it) }
    corepack.orNull?.let { systemProperty("osera.corepack", it) }
    node.orNull?.let { systemProperty("osera.node", it) }
    ruby.orNull?.let { systemProperty("osera.ruby", it) }
}
