# How Build Tooling Treats an OSERA Backpatch

FINOS OSERA evaluated several ways to version a backpatch. On the
JVM it is `2.14.1.1-osera-00001` when the base version is numeric, `5.2.19.RELEASE-osera-00001`
when it already ends in a qualifier. On npm it is `1.4.2-osera-00001`, a plain SemVer 2 prerelease
of the maintainer's next patch version. On Python it is `1.4.1+osera.1`, a PEP 440 local label on
the release being patched. They differ because the JVM's build tools do not implement SemVer and
npm's resolver does, and Python's PEP 440 is neither SemVer nor Maven's ordering. That is the whole
of the argument, and it is chapter 1.

This book is the evidence behind those choices, which is to say what the toolchains actually do
with each candidate rather than what their comparators are documented to do.

Every cell in every table came out of `./gradlew tck` in this repository. It drives the real
implementations: Maven's resolver, a real Gradle 9.8.0 build through the tooling API, npm 11.4, pnpm
9.15, Yarn Berry 4.18 and Yarn Classic 1.22, OpenRewrite's dependency recipes, Renovate 41.173.1 in
its own Node process, Dependabot 0.394.0 in its own Ruby process, and pip 26.3, uv 0.13.9,
pip-compile from pip-tools 7.7.0 and Poetry 2.5.2. They run against a mock Maven 2 repository
serving HTTPS alongside real Maven Central, a mock npm registry that holds a producer's versions and
proxies everything else to npmjs, and two mock Python package indexes, a mirror and a patch index,
holding only synthetic packages. Where a question is about which version a resolver picks, the
answer is read back out of a real build, a real install, pip's dry-run install report, or the
lockfile uv, pip-compile or Poetry writes, rather than inferred. There are two exceptions: the CARE
comparison in chapter 4, which chapter 4 says is reasoning, and Dependabot on Python, whose cells
read "not run" for a reason chapter 3 gives.

## Contents

1. [The OSERA Versioning Standard](01-osera-versioning-standard.md)
&nbsp;&nbsp;&nbsp;&nbsp;What CARE specifies, the one thing we changed about it, what freezing the
fourth segment at `.1` buys and costs, why npm needs a different format entirely, and why Python needs a third and does better with a local label than with a post-release.

2. [Dynamic Version Resolution Against OSERA Backpatches](02-dynamic-versions.md)
&nbsp;&nbsp;&nbsp;&nbsp;Maven ranges and Gradle dynamic versions against a repository holding a
backpatch. Maven takes every one, Gradle takes them on numeric version lines and none on
`.Final`-style ones, and one rule in its comparator accounts for all of it. Then npm, where twelve
of fifteen declared ranges never reach the backpatch, which is why a remediator is mandatory there
and which constraint it should write.
Then Python, where most declarations reach the backpatch unaided if it is served from the index the consumer already uses, a uv override covers the rest unless the lock is split by Python, and a locked project stays put until something re-resolves it.

3. [What Remediation Tools Do](03-remediation-tools.md)
&nbsp;&nbsp;&nbsp;&nbsp;Thirty-three ways a JVM build can arrive at a version, thirteen of them
Gradle version catalogs, and three tools against them: one column green throughout, three distinct
reasons the other two are not, and a collision with Jackson's own security numbering. Then the same
question on npm, where the columns come out in a different order and a catalog is the one table
OpenRewrite does not win.
Then Python, where the job is a lockfile that moves and an override that no tool writes, and only OpenRewrite's exact pin gets a project there.

4. [When Two Producers Patch the Same Release](04-conflicting-producers.md)
&nbsp;&nbsp;&nbsp;&nbsp;Six backpatches from three producers and what each tool takes when nobody
names one, the question about the producer token that we think the standard still has to answer,
the npm constraint that names a producer without being able to hold a consumer to it, and the Python
range that cannot name one at all.

## Reading a red cell

The suite runs with `ignoreFailures`, because a tool declining to select a backpatch is the
measurement rather than a broken build. Seven kinds of red turn up and the chapters try to keep them
apart.

**The format.** A tool found the backpatch and would not take it on account of how it is spelled.
On the JVM this is a tool ranking it below the release it patches; on npm nothing ranks it wrongly,
and the refusal is categorical instead, because a range does not consider a prerelease at all
unless it names one.
On Python it is a plain `==1.4.1` refusing the post-release spelling chapter 1 rejects, and three requirements refusing either spelling. An exclusive `>1.4.1` does not match a post-release or local version of the release it names. A pin that already names a local label, `==1.4.1+cpu`, and a parent's `===1.4.1` are compared as strings.

**The deployment.** The tool would take the backpatch and cannot see it, because of where it is served from. This is uv with the patch index as the primary index rather than merged into the mirror, in chapter 2; as an extra index, uv sees the backpatch and misses the maintainer's later fix instead.

**The lockfile.** The declaration admits the backpatch and the lockfile still holds the vulnerable version, because a lock is not re-resolved when a new version appears. This is uv and Poetry in chapter 2, a hash-checked install from a pip-compile lockfile written before the backpatch, and most of the Python reds in chapter 3, where a tool left the declaration right and the lock where it was.

**The coverage.** The backpatch or the override does not cover what the consumer runs. These are Python's alone, in chapter 2: a backpatch with fewer Pythons or wheels than its release, a release the producer left unpatched, and one override on a lock split by Python.

**The build tool.** A feature nobody has implemented makes the cell red whatever the version is
called, which is most of Renovate's column in chapter 3, all four npm columns on a transitive
dependency, and every Python column that ran on one.

**The tool that did act and got it wrong.** Rarer and worse, because it looks like a fix. There are
two: Renovate moving a shared Gradle `version.ref`, and OpenRewrite taking a package out of an npm
catalog rather than updating it.

**A defect upstream of the scheme.** A tool that did the right thing and had it eaten by a bug with
nothing to do with versioning. All of these are OpenRewrite's, all are in one recipe, and all
reproduce on an ordinary version bump with no backpatch involved. They are red here because the
suite reports what happened, not because they say anything about OSERA, and they are the reds this
working group can turn green itself.
