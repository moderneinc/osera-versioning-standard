# What Remediation Tools Do

OpenRewrite, Renovate and Dependabot each have two jobs here, which are to find the producer's
backpatch among the versions a repository advertises and then to edit whichever part of the build
actually decides the version. The second job is harder than the first, and it is where most of the
red below comes from, so most of these cells say more about the tool than they do about the
version we picked.

We give all three the producer's identity, OpenRewrite through a `versionPattern` of
`(\.[A-Za-z]\w*)?-osera-\d+` and Renovate through an `allowedVersions` of `/-osera-\d+$/`, and the
two need it for different reasons.

OpenRewrite will not select a backpatch without it. `VersionComparator.checkVersion` asks for a
release, and it recognizes only `.final`, `.ga` and `.release` as release qualifiers, so anything
else carrying a qualifier fails the check and an unpatterned `latest.patch` never reaches
`2.14.1.1-osera-00001`. Renovate is the opposite: its `maven` module derives a qualifier type and
returns null for a word it does not know, and its `gradle` module tests against a fixed set of
unstable words, so both of them read `osera` as stable and would happily consider the backpatch.
We give Renovate `allowedVersions` anyway, so that it proposes the producer's line rather than
whatever is newest on the coordinate, which is what a consumer who has chosen a producer wants.
Either way somebody has to name the producer, and chapter 4 is what happens when nobody does.

Each row is a build that declares a vulnerable version one particular way, against a repository
holding an OSERA backpatch of it, and a check means the tool made the change that fixes the build.

## Maven

| how the version reaches the dependency | OpenRewrite | Renovate | Dependabot |
|---|---|---|---|
| literal `<version>` | ✅ | ✅ | ❌ |
| transitive, nothing declared to edit | ✅ | ❌ | ❌ |
| `${property}` in the same pom | ✅ | ✅ | ❌ |
| `<dependencyManagement>` in the same pom | ✅ | ✅ | ❌ |
| BOM imported with `<scope>import</scope>` | ✅ | ❌ | ❌ |
| a `<plugin>`'s own dependency | ✅ | ✅ | ❌ |
| parent property, child without `<version>` | ✅ | ✅ | ❌ |
| `spring-boot-starter-parent` manages it | ✅ | ❌ | ❌ |
| literal, OSGi-qualified base version | ✅ | ✅ | ❌ |
| two backpatches published, newest wins | ✅ | ✅ | ❌ ¹ |
| | **10 / 10** | **7 / 10** | **0 / 10** |

¹ Dependabot did make a change here, to the wrong version, which is the last section of this
chapter.

## Gradle

| how the version reaches the dependency | OpenRewrite | Renovate | Dependabot |
|---|---|---|---|
| string notation | ✅ | ✅ | ❌ |
| transitive, nothing declared to edit | ✅ | ❌ | ❌ |
| a `def` the notation interpolates | ✅ | ✅ | ❌ |
| `gradle.properties` | ✅ | ✅ | ❌ |
| map notation | ✅ | ✅ | ❌ |
| Gradle's own `platform()` | ✅ | ❌ | ❌ |
| Kotlin DSL | ✅ | ✅ | ❌ |
| `io.spring.dependency-management` BOM | ✅ | ❌ | ❌ |
| string notation, OSGi-qualified base version | ✅ | ❌ | ❌ |
| two backpatches published, newest wins | ✅ | ✅ | ❌ |
| | **10 / 10** | **6 / 10** | **0 / 10** |

Version catalogs get their own table below, because there are thirteen of these rows and they do
not agree with each other.

## Gradle version catalogs

A catalog is not another declaration form, it is a small file format with several spellings of the
same entry and several ways for a build script to ask for one. A tool that reads one spelling does
not necessarily read the rest, so each gets a row. Every build below reaches `log4j-core` through a
catalog and differs only in how the catalog writes the version down.

| how the catalog holds the version | OpenRewrite | Renovate | Dependabot |
|---|---|---|---|
| `module` and a literal version | ✅ | ✅ | ❌ |
| string notation, `"group:name:version"` | ✅ | ✅ | ❌ |
| `group` and `name` rather than `module` | ✅ | ✅ | ❌ |
| `version.ref`, one library on the alias | ✅ | ✅ | ❌ |
| `version.ref` shared with a library that has no backpatch | ✅ | ❌ | ❌ |
| `version = { require = "…" }` | ✅ | ✅ | ❌ |
| `version = { strictly = "…" }` | ✅ | ✅ | ❌ |
| a catalog file that is not `gradle/libs.versions.toml` | ✅ | ✅ | ❌ |
| declared in `settings.gradle` rather than in TOML | ✅ | ✅ | ❌ |
| `settings.gradle`, `versionRef` into a named version | ✅ | ✅ | ❌ |
| `settings.gradle.kts` | ✅ | ✅ | ❌ |
| consumed through `libs.bundles.logging` | ✅ | ✅ | ❌ |
| consumed through `platform(libs.jackson.bom)` | ✅ | ✅ | ❌ |
| | **13 / 13** | **12 / 13** | **0 / 13** |

Both tools find a catalog whatever file it lives in and whichever DSL declares it, and both read a
version whether it is a string or a constraint of `strictly`, `require` and `prefer`. One red cell
is left, and it is the interesting one.

Renovate's single failure is not a refusal. It is the only cell in this chapter where a tool leaves
the build worse than it found it. Two libraries share a version declaration, one of them has a
backpatch and the other does not, and Renovate moves the declaration:

```diff
 [versions]
-log4j = "2.14.1"
+log4j = "2.14.1.1-osera-00001"

 [libraries]
 log4j-api = { module = "org.apache.logging.log4j:log4j-api", version.ref = "log4j" }
 log4j-core = { module = "org.apache.logging.log4j:log4j-core", version.ref = "log4j" }
```

`log4j-api` now points at a version nobody published, and the build stops resolving. OpenRewrite
detaches the patched library to a version of its own instead and leaves the declaration alone,
which is the answer the alias can actually support. Sharing an alias is the normal way to write a
catalog — it is how a catalog says two artifacts ship together — and a producer backpatching one
artifact of a family is the normal case for OSERA, so the two meet more often than this one row
suggests.

What we have not measured: `enforcedPlatform`, catalogs consumed from `buildSrc` or a plugin, and
`[plugins]` entries, which OSERA's backpatches do not currently reach.

## Why the red cells are red

Dependabot's column is red everywhere and ordering has nothing to do with it. Its Maven and Gradle
update checkers end in `Shared::SharedVersionFinder#suffix_compatible?`, which requires a
candidate's suffix to equal the current version's, and a dependency sitting at an unqualified
release has no suffix while every backpatch we publish has one. The check fails before anything
compares which version is newer. Dependabot's own version classes are fine (both `Maven::Version`
and `Gradle::Version` rank `-osera-00001` above the release it patches, and neither calls it a
pre-release), but nothing reaches them.

Renovate edits version literals it can find in a file, and all but two of its red cells are a build
with no literal to edit, whether that is a transitive dependency, an imported BOM, or a parent that
manages the version. It has no notion of adding a constraint or writing a `<dependencyManagement>`
block that was not already there, so it reports, correctly, that there is nothing to update. The
other of the two is the shared version declaration in the catalog table above, which is the
opposite failure: it finds a literal, edits it confidently, and edits the wrong one.

The exception among the rest is the OSGi-qualified row in Gradle, which has a literal sitting
right there and is red anyway. Renovate picks a versioning module per manager, and its `gradle`
module reproduces Gradle's own ordering, under which `5.2.19.RELEASE-osera-00001` is older than
the release it patches. That is chapter 2's result arriving one level up: Renovate declines to
offer a downgrade, and it is right that it would be one by Gradle's reckoning. The same row in
Maven is green.

On the JVM, OpenRewrite has no red cells. It makes the change that fixes the build in all thirty-three, which is worth stating plainly because it is the only column in these tables that does, and because it sets the bar the other two are being measured against rather than being a result about OSERA. Nothing here says a backpatch is easy to consume in general; it says one tool has implemented every way a build can hold a version, and that a consumer who is not using it will hear about a backpatch only in the rows where their tool happens to look.

## Picking the newest backpatch

The last row of each table is the one that exercises the counter. We publish two backpatches of the
same release, `2.12.6.1-osera-00001` and `2.12.6.1-osera-00002`, whose numeric parts are identical
at `2.12.6.1`, so nothing in the numeric comparison separates them. A tool that gets this right is
comparing `osera-00001` against `osera-00002` as strings, and OpenRewrite and Renovate both do, in
both build tools.

## Jackson was already using that number

Dependabot failed that row differently from all the others, in that it actually made a change:
`2.12.6` to `2.12.6.1`.

`2.12.6.1` is a real Jackson release. Jackson publishes a fourth numeric segment for its own
security micro-releases, and Central holds `2.12.6.1`, `2.12.7.1`, `2.12.7.2`, `2.13.2.1`,
`2.13.2.2`, `2.13.4.1` and `2.13.4.2`, so an OSERA backpatch of `2.12.6` and Jackson's own patch of
`2.12.6` want the same four numbers. OpenRewrite and Renovate never saw the collision because their
producer pattern excludes anything without `-osera-` in it, while Dependabot, which we give a
version ceiling rather than a producer, took the maintainer's release instead of ours.

CARE asks a backpatch to "avoid consuming the maintainer's next standard version when feasible,"
and a frozen `.1` does that on a project that never uses a fourth segment and does the opposite on
a project that reserves the fourth segment for exactly this kind of release. The ordering still
works out (Maven ranks `2.12.6.1-osera-00001` above `2.12.6.1` and Gradle ranks it below), but a
producer patching Jackson is publishing into numbering its maintainer is actively using, and we
think the standard should say which of the two wins when both exist.

## npm

Chapter 2 showed that a remediator is mandatory here, which makes this section load-bearing in
a way the JVM tables are not. On the JVM a consumer with a dynamic version gets the backpatch
whether or not any of these tools ever runs. On npm nobody gets it unless one of them rewrites a
declaration.

Renovate appears twice. On the JVM it reads `osera` as a stable qualifier and would consider the
backpatch unprompted, so one column is enough; on npm the backpatch is a prerelease and Renovate
ships `ignoreUnstable: true`, which excludes it before any comparison happens. A consumer who
installs Renovate and configures nothing therefore gets a different answer from one who has been
told what to set, and the difference is itself something the standard has to tell people. The stock
column passes exactly what `getOptions()` reports as shipped, so that it measures a consumer who
changed nothing rather than one this suite half-configured. The configured column sets
`allowedVersions` to the producer's line and `ignoreUnstable: false`, and those two are the whole of
what is required: with everything else left at its shipped value the column's cells are unchanged.

Dependabot gets neither. On the JVM it is given a version ceiling, because it has no way to say
"only versions matching the producer's pattern" and a ceiling is the nearest thing. Here it is given
nothing to rule out, because what an unconfigured consumer is offered is itself part of what this
section measures.

### How the version reaches the dependency

| how the version reaches the dependency | OpenRewrite | Renovate (stock) | Renovate (configured) | Dependabot |
|----------------------------------------|-------------|------------------|-----------------------|------------|
| literal constraint in `dependencies`   | ✅ ¹         | ❌                | ✅                     | ❌          |
| a workspace member declares it         | ✅ ¹         | ❌                | ✅                     | ❌          |
| two backpatches published, newest wins | ✅           | ❌                | ✅                     | ❌          |
| transitive, nothing declared to edit   | ❌           | ❌                | ❌                     | ❌          |
|                                        | **3 / 4**   | **0 / 4**        | **3 / 4**             | **0 / 4**  |

¹ On npm and Yarn Berry. The same cell is red on pnpm, for a reason that has nothing to do with
backpatches; "Why the red cells are red" below has it. The third row carries no footnote because it
is asked of npm alone: which of two backpatches a tool picks is a comparison between versions, and
no package manager takes part in it.

Four rows where the JVM has thirty-three, and the gap is the ecosystem rather than the effort. Ten
of Maven's and Gradle's rows are version properties, parent poms, `dependencyManagement`, imported
BOMs, plugin dependencies and two DSLs, and a `package.json` has an analogue for none of them: it
is JSON, so there is no variable to interpolate and one way to write a dependency. What npm does
have is a catalog, and that gets its own table below, exactly as Gradle's does.

### Catalogs

pnpm and Yarn both let a version live outside the manifest, in a file of their own, with the
manifest holding a bare `catalog:` reference. It is the same idea as a Gradle version catalog and
it is measured the same way, one row per spelling, because a tool that reads one spelling does not
necessarily read the rest.

| where the catalog lives                | OpenRewrite | Renovate (stock) | Renovate (configured) | Dependabot |
|----------------------------------------|-------------|------------------|-----------------------|------------|
| `pnpm-workspace.yaml`, default catalog | ❌           | ❌                | ✅                     | ❌          |
| `pnpm-workspace.yaml`, named catalog   | ❌           | ❌                | ✅                     | ❌          |
| `.yarnrc.yml`, default catalog         | ❌           | ❌                | ❌                     | ❌          |
| `.yarnrc.yml`, named catalog           | ❌           | ❌                | ❌                     | ❌          |
|                                        | **0 / 4**   | **0 / 4**        | **2 / 4**             | **0 / 4**  |

This is the only table in the book where OpenRewrite is not the column that works and configured
Renovate is. It is also the only place a spelling makes the difference: Renovate handles both pnpm
catalogs and neither Yarn one.

OpenRewrite's cell is not a refusal, which makes it the more interesting red in the table. There is
no occurrence of `catalog` anywhere in `rewrite-javascript`, so the recipe does not know the
feature exists. What it does instead is treat the string `catalog:` as a version literal and
overwrite it:

```diff
   "dependencies": {
-    "acme-logger": "catalog:"
+    "acme-logger": "~1.4.2-osera-00001"
   }
```

The catalog file is left alone. The build still resolves, and in a one-member workspace it even
installs the right version, which is what makes it worse than doing nothing: the package has been
quietly taken out of the catalog. In a real workspace that fixes one member, leaves the others on
the vulnerable version, and removes the single declaration that was keeping them in step. It is the
same class of failure as Renovate's shared `version.ref` earlier in this chapter, where a tool
finds a literal, edits it confidently, and edits the wrong thing.

### The override works, the automation does not

A transitive dependency is the case a backpatch most often exists for, and it is the one row where
every column is red.

The mechanism itself is sound. Each manager spells "pin this package wherever it appears" its own
way, and each one honours it for a package the consumer never declared. Yarn Classic 1.22 joins the
table here, where it is absent from the rest of the chapter, because it accepts three spellings of
its key and does not treat them alike:

|              | key                         | installs the backpatch from it |
|--------------|-----------------------------|--------------------------------|
| npm          | `overrides`                 | ✅                              |
| pnpm         | `pnpm.overrides`            | ✅                              |
| Yarn Berry   | `resolutions`               | ✅                              |
| Yarn Classic | `resolutions`, plain name   | ✅                              |
| Yarn Classic | `resolutions`, `**/name`    | ✅                              |
| Yarn Classic | `resolutions`, `name@range` | ❌                              |

The last row is a parsing bug old enough to have been reported before this suite existed: given
`acme-logger@~1.4.1` Yarn Classic splits at the `@` and goes looking for `~1.4.1@~1.4.2-osera-00001`.
Any advice that mentions `resolutions` has to say which of the three forms to write.

So the override reaches the consumer. What no tool does is produce one.

Renovate does not act at all, in either column, and it is right not to: its transitive path is
`vulnerabilityAlerts` with `rangeStrategy: update-lockfile`, driven by an alert feed rather than by
the lookup this suite calls. Dependabot sees the subdependency and cannot move it, asked through
both of its unlock strategies. OpenRewrite writes the correct override key for the manager, and
then leaves the lockfile pinning the vulnerable version, so the manifest and the lock disagree and
`npm ci` refuses the result with `EUSAGE`. A commit that does not build is not a remediation.

### Why the red cells are red

**Dependabot** is red everywhere, as on the JVM, and it is worth saying plainly that the reason is
different. The JVM columns die in `Shared::SharedVersionFinder#suffix_compatible?`. The npm column
dies in `filter_prerelease_versions`, which drops a prerelease unless the current version or a
declared requirement is already a prerelease at the same tuple. A consumer sitting on `~1.4.1` is
neither, so the backpatch is filtered before anything compares versions. Dependabot can sustain a
line once a remediator has put a consumer on it, and even then only with `ignored_versions` holding
it below the next minor. It cannot start.

**Renovate, unconfigured**, is red everywhere too, and not because it does nothing. It offers two
updates and opens a pull request for each: a minor to `~1.5.0` and a major to `~2.0.0`. Dependabot
offers the major. So a consumer held on `1.4.x` is handed a choice between leaving the line and
leaving the major version, and neither reaches the backpatch. That is worse than missing it,
because it looks like an answer, and the one most likely to be taken is the minor.

**OpenRewrite**'s reds are two defects in `UpgradeTransitiveDependencyVersion`, and both reproduce
on an ordinary version bump with no backpatch involved. `NativeLockEngine` defers an override edit
with `RESOLUTION_REQUIRED`, a reason listed in `RESOLVABLE_REASONS`, and the whole-closure resolver
it falls back to has no notion of overrides, so it recomputes the same graph and reports success.
Separately the recipe never stabilises on pnpm, which is what the footnote in the first table
refers to: run the two composed recipes apart and `UpgradeDependencyVersion` converges there while
the transitive one does not.

### What we have not measured

Bun, which is a fourth package manager this suite does not run. Yarn's `workspace:`, `patch:` and
`portal:` protocols, which cannot carry a third-party backpatch, and `npm:` aliasing, which is the
scoped-republication proposal chapter 1 records as ruled out. Transitive remediation on pnpm and
Yarn Berry, which needs a lockfile fixture in each of their formats: the override half of that
question is measured on all three managers above, and the half that is missing would be red for the
upstream defect already described.

## Python

Chapter 2 leaves a Python tool less to do than an npm one. A consumer whose declaration already reaches the backpatch needs only a lockfile that moves, and one whose declaration does not needs `~=1.4.1` written as a uv override, if its lock holds one version of the package. The question for each tool is whether it does either.

Each row is a uv project locked by uv before the backpatch was published, or before the second one was where the row says so, against the merged index chapter 2 recommends. The mirror holds `1.5.0` only in the rows that name it. A check means `uv.lock` holds our newest backpatch afterwards and `uv lock --check` passes.

### How the version reaches the dependency

| the project, locked | OpenRewrite (`==1.4.1`) | OpenRewrite (exact) | OpenRewrite (`~=1.4.1`) | OpenRewrite (constraint) | Renovate (stock) | Renovate (configured) | Dependabot |
|---|---|---|---|---|---|---|---|
| declares `==1.4.1`, `1.5.0` shipped | ❌ `1.4.1` | ✅ | ❌ `1.4.1` | ❌ `1.4.1` | ❌ `1.5.0` | ❌ `1.4.1` | not run |
| declares `>=1.4,<2` | ❌ `1.4.1` | ✅ | ❌ `1.4.1` | ❌ `1.4.1` | ❌ `1.4.1` | ❌ `1.4.1` | not run |
| a parent allows `>=1.4,<2` | ❌ `1.4.1` | ❌ `1.4.1` | ❌ `1.4.1` | ❌ `1.4.1` | ❌ `1.4.1` | ❌ `1.4.1` | not run |
| declares `>=1.4,<2`, on our first backpatch when the second ships | ❌ the first | ✅ | ❌ the first | ❌ the first | ❌ the first | ❌ the first | not run |
| declares `>=1.4,<2`, locked on `1.4.1` for one Python and `1.5.0` for the rest, both patched | ❌ both | ❌ both | ❌ both | ❌ both | ❌ both | ❌ both | not run |
| | **0 / 5** | **3 / 5** | **0 / 5** | **0 / 5** | **0 / 5** | **0 / 5** | |

OpenRewrite gets a column for each requirement its recipes can write: `UpgradeDependencyVersion` with `==1.4.1`, with the backpatch exactly or with `~=1.4.1`, and `UpgradeTransitiveDependencyVersion`, which writes a constraint. It is handed the version rather than a producer pattern, so these columns measure only the edit.

Renovate's stock and configured columns mean what they do on npm. The configured one sets `allowedVersions` to `/[+.]osera\.\d+$/`, which it needs because a local label is not a prerelease: without it Renovate proposes whatever is newest on the package, the stock column's `1.5.0`.

**Only OpenRewrite's exact pin gets there, and it writes the pin chapter 2 argues against.** It rewrites the declaration to `==1.4.1+osera.1` and regenerates `uv.lock` in the same change, which is the lockfile move a locked consumer needs. On our first backpatch, the recipe runs after our second ships and pins that one. A pin written for the first admits nothing else, so, as chapter 2's exact pin shows, it would stay on the first after our second backpatch and after the maintainer's `1.4.2`. Told to write `~=1.4.1`, OpenRewrite rewrites a declared range, not a `==1.4.1` pin, and keeps the version already locked. No tool writes it as an override, none picks it unprompted, and nothing reaches the transitive row, where on npm OpenRewrite at least wrote the override before breaking the lockfile.

### Why the red cells are red

**OpenRewrite**, told to write `==1.4.1` or `~=1.4.1`, changes nothing where the declaration already says `==1.4.1`, and where it rewrites one it regenerates the lock around the version already locked, because both still admit `1.4.1`. Those are lockfile reds. From our reading of `rewrite-python`, `UvLockEngine.applyChange` keeps a locked version that still satisfies the new requirement, so a recipe that re-resolved the package it changed, as `uv lock --upgrade-package` does, would move these locks. `UpgradeTransitiveDependencyVersion` left every project as it found it. It edits only inside a dependency array that already exists (`PyProjectHelper.isInsideDependencyArray`), so it can add to a `[tool.uv] constraint-dependencies` array but not create one, and these projects have none. We read that as a missing feature.

On the lock split by Python, every requirement that changes the declaration stops at the same error, `RESOLUTION_REQUIRED: Editing a fork-duplicated package is not supported by the native engine`, and the lock stays as it was, so `uv lock --check` no longer passes. These recipes also take one version, where this project needs two.

**Renovate** runs its `pep621` manager with `rangeStrategy: auto` and updates `uv.lock` through uv. Where a range already admits the backpatch it offers nothing, because there is nothing newer to write into the declaration. Against a `==1.4.1` pin, stock Renovate moves the consumer off the line to `1.5.0`, and configured Renovate does nothing. Reading `lookup/current.js` explains why: it takes the highest version a declaration admits as the version the project is on, without reading `uv.lock`, and `==1.4.1` admits our backpatch.

**Dependabot** is not run. From its 0.394.0 source, its uv support installs its helpers into, and runs `uv lock` through, the pyenv in its own Docker image, so there is nothing to drive outside that image.

### What we have not measured

The tools against a patch index not merged with the mirror. Renovate's `update-lockfile`, the `vulnerabilityAlerts` path the npm section describes, which by its uv manager's source runs `uv lock --upgrade-package` and so might move the range rows, and its `lockFileMaintenance`. pip, pip-compile and Poetry projects, a `requirements.txt` or a `poetry.lock` under Renovate's managers or OpenRewrite's recipes, since every row here is a uv project. Projects that already have a `constraint-dependencies` array, which `UpgradeTransitiveDependencyVersion` would have something to add to. A recipe that writes `~=1.4.1` as a uv override, which is chapter 2's recommendation and which none of the recipes run here does.
