# Dynamic Version Resolution Against OSERA Backpatches

A build with a dynamic version will take a backpatch without anybody deciding to take it, which is
either the fastest remediation path available or the accidental-precedence problem the issue
raises, depending mostly on whether you are the producer or the consumer. Which one you get comes
down to whether the resolver ranks the backpatch above the release it patches, and the two
resolvers do not agree about that as often as you would hope.

Each row below publishes one backpatch of the named release into a repository the build can see,
next to real Maven Central, and then reads back what the tool resolved. A check means the backpatch
won, and an x names what won instead.

## Maven

| version range | base | selects the backpatch |
|---|---|---|
| `[2.14,2.15)` | `2.14.1` | ✅ |
| `[2.14.1,2.15)` | `2.14.1` | ✅ |
| `(2.14.1,2.15)` | `2.14.1` | ✅ |
| `[4.1.68,4.1.69)` | `4.1.68.Final` | ✅ |
| `(4.1.68,4.1.69)` | `4.1.68.Final` | ✅ |

Maven takes the backpatch under every constraint we tried. The two rows with an exclusive lower
bound are the ones that prove it, since `(2.14.1,2.15)` cannot contain `2.14.1` and anything
selected out of it has to rank strictly above the release being patched. Maven sorts an
unrecognized qualifier after the release, and `-osera-00001` is unrecognized, so it clears the
bound.

The netty rows behave like the log4j rows because Maven treats `.Final` as an alias for the release
qualifier, which puts `4.1.68.Final` and `4.1.68` at the same point in its order and lets a range
written with plain numeric bounds still reach the line.

## Gradle

| dynamic version | base | selects the backpatch |
|---|---|---|
| `2.14.+` | `2.14.1` | ✅ |
| `[2.14,2.15)` | `2.14.1` | ✅ |
| `[2.14.1,2.15)` | `2.14.1` | ✅ |
| `(2.14.1,2.15)` | `2.14.1` | ✅ |
| `4.1.68.+` | `4.1.68.Final` | ❌ `4.1.68.Final` |
| `[4.1.68.Final,4.1.69.Final)` | `4.1.68.Final` | ❌ `4.1.68.Final` |
| `(4.1.68.Final,4.1.69.Final)` | `4.1.68.Final` | ❌ nothing resolves |

One rule in Gradle's comparator accounts for every cell there. Gradle splits a version into parts
on `.`, `-` and `+`, compares them pairwise, and when one version turns out to be the other plus
extra parts it decides on the first extra part alone, so that a numeric part makes the longer
version greater and a word Gradle does not recognize makes it lesser. The words it recognizes are
`dev`, `rc`, `snapshot`, `final`, `ga`, `release` and `sp`, which is the whole of `SPECIAL_MEANINGS`
in `StaticVersionComparator` in the 9.8.0 distribution these tests run against. It has never heard
of `osera`.

So `2.14.1.1-osera-00001` is `2.14.1` plus `1`, a number, and it wins. `4.1.68.Final-osera-00001`
is `4.1.68.Final` plus `osera`, a word, and it loses, which means Gradle reads the backpatch as
older than the release it patches and treats selecting it as a downgrade.

That failing arm is CARE's alternate format, which has no numeric segment to work with by
construction, so any producer following CARE gets the same result on the same libraries. Those
libraries are Spring 5.2 and earlier, Boot 2.3 and earlier, Netty, Hibernate and the JBoss stack,
which is a large enough slice that a producer publishing under OSERA today should expect their
backpatches of it to be invisible to Gradle's version selection and to arrive only through the
tools in chapter 3.

## A Gradle range needs the qualifier in its bounds

We had all three netty rows failing with `nothing resolves` at first, which looked like a verdict
on the version format until we ran the same dynamic versions with nothing published at all. Against
Maven Central on its own, no mock repository and no backpatch:

| artifact | dynamic version | resolves to |
|---|---|---|
| `io.netty:netty-codec-http` | `[4.1.68,4.1.69)` | nothing resolves |
| `io.netty:netty-codec-http` | `[4.1.68.Final,4.1.69.Final)` | `4.1.68.Final` |
| `io.netty:netty-codec-http` | `4.1.68.+` | `4.1.68.Final` |
| `org.apache.logging.log4j:log4j-core` | `[2.14,2.15)` | `2.14.1` |

It turns out that a Gradle range whose bounds are numeric cannot reach a line whose versions end in
`.Final`, even though the prefix form reaches it and the identical range shape works fine on a
numeric line. Maven has no such requirement. That is why the netty bounds are written out in full
in the Gradle table, since with numeric bounds those rows fail no matter what is published and only
measure Gradle's range parser.

## npm

The question changes shape here. On the JVM a dynamic version is something a build opts into, and
the two tables above measure builds that went looking for one. On npm every dependency is a range
unless somebody went out of their way, because `^` is what `npm install` writes, so the equivalent
table is not about an unusual build. It is about all of them.

Every row below runs against the same registry, which holds a realistic history rather than a
convenient one:

```
1.4.0   1.4.1   [1.4.2-osera-00001]   1.5.0   2.0.0        dist-tag latest = 2.0.0
```

A backpatch exists because the maintainer has moved on, so the maintainer has moved on. The whole
table depends on it. Publish nothing above the line being patched and a caret has nowhere to float
to, so it reaches the backpatch and looks like the better recommendation; publish the `1.5.0` that
really exists and it never reaches it at all.

It also decides who the chapter is about. A consumer declaring `^1.4.1` floats to `1.5.0` the moment
it ships and never needed a backpatch at all. The population a backpatch exists for is the one
**held on the line**: `~1.4.1`, `1.4.x`, an exact pin, or a transitive pin they do not control. The
caret rows are below to show that they are not the case of interest.

### What a declared range resolves to

| declared | resolves to | reaches the backpatch |
|---|---|---|
| `~1.4.1` | `1.4.1` | ❌ |
| `1.4.x` | `1.4.1` | ❌ |
| `1.4.1` | `1.4.1` | ❌ |
| `^1.4.1` | `1.5.0` | ❌ |
| `^1.4.1-0` | `1.5.0` | ❌ |
| `^1.4.2-0` | `1.5.0` | ❌ |
| `>=1.4.1 <2.0.0` | `1.5.0` | ❌ |
| `1.4.1 - 1.5.0` | `1.5.0` | ❌ |
| `1.x` | `1.5.0` | ❌ |
| `>=1.4.1` | `2.0.0` | ❌ |
| `*` | `2.0.0` | ❌ |
| (no constraint) | `2.0.0` | ❌ |
| `~1.4.2-0` | `1.4.2-osera-00001` | ✅ |
| `~1.4.2-osera-00001` | `1.4.2-osera-00001` | ✅ |
| `1.4.2-osera-00001` | `1.4.2-osera-00001` | ✅ |
| | | **3 / 15** |

Twelve of fifteen miss, and the twelve are not all the same miss. Three of them leave a consumer
sitting on `1.4.1`, the vulnerable version, which is the harm the backpatch was published to
prevent. The other nine move the consumer to `1.5.0` or `2.0.0`, which fixes the vulnerability by
migrating them off the line they were held on, and a consumer who could accept that was never in
the population this chapter is about.

One rule accounts for the whole table. §11 gives a prerelease lower precedence than the release it
hangs off, and node-semver turns that into a policy: a range does not match a prerelease unless the
range itself names a prerelease at the same `[major, minor, patch]` tuple. `~1.4.1` is not such a
range, so `1.4.2-osera-00001` is invisible to it even though it is numerically in reach. The three
rows that work are the three that say a prerelease of `1.4.2` out loud.

**So a remediator is mandatory on npm.** That is the difference from the JVM, where chapter 3 is
about tools reaching declarations that a dynamic version would have reached on its own. Here there
is no dynamic version that gets there, and a backpatch nobody's tooling rewrites is a backpatch
nobody installs.

### The three package managers agree

The table above is npm's. pnpm 9.15 and Yarn Berry 4.18 were asked the four rows that discriminate,
and gave npm's answer to all four, including `^1.4.1` landing on `1.5.0`.

Worth asking rather than assuming, even though all three resolve through `node-semver`. A package
manager can put a policy of its own in front of the resolver: pnpm has a `resolution-mode` setting
that can make a range prefer the lowest version satisfying it rather than the highest, and a
consumer under it would sit on `1.4.1` and be in the held-on-the-line population rather than out of
it. Neither manager's settings changed an answer here. The section below is what it looks
like when one does.

### Which constraint a remediator should write

The table above says a tool has to write something. It does not say what.

Only two of the three candidates reach the backpatch at all. The caret misses it on every row
below, for the same reason `^1.4.1` misses it above: `1.5.0` exists, and a caret takes it. The rest
of the table is what happens to the other two as the registry fills up.

| the registry also holds | `~1.4.2-osera-00001` | `1.4.2-osera-00001` | `^1.4.2-osera-00001` |
|---|---|---|---|
| nothing more | the backpatch | the backpatch | `1.5.0` |
| our own second backpatch | `…-00002` | the backpatch, stuck | `1.5.0` |
| the maintainer's `1.4.2` | `1.4.2` | the backpatch, stuck | `1.5.0` |
| the maintainer's `1.4.2` and `1.4.3` | `1.4.3` | the backpatch, stuck | `1.5.0` |
| the maintainer's unreleased `1.4.2-rc.1` | `1.4.2-rc.1` | the backpatch | `1.5.0` |
| a rival producer's `1.4.2-zenith-00001` | `1.4.2-zenith-00001` | the backpatch | `1.5.0` |

**There is no safe constraint, and the standard has to say which failure it prefers.**

The caret is out on the first row. It abandons the line for `1.5.0` before anything else has
happened, which is the one thing a consumer held on `1.4.x` cannot do, so it fails at the only job
it was given.

The exact pin never takes anything it was not given, which is its virtue and its defect. It is
immune to the last two rows, and it also never takes the maintainer's own fix: a consumer pinned to
`1.4.2-osera-00001` stays there after `1.4.2` ships, holding a private build of a package that has
been properly fixed, and only another remediation run moves them.

The tilde is the recommendation, and it earns it on rows two through four. It picks up our second
backpatch with no tool involved, and it hands the consumer back to the maintainer the moment the
maintainer ships, which is exactly the lifecycle a backpatch is supposed to have. A remediator is
then needed precisely once, to move a consumer from a stable range onto the line.

Rows five and six are what it costs, and they are the same cost twice: a tilde admits the whole
prerelease tuple, so it admits anything else published at `1.4.2-*`. That means the maintainer's
unreleased release candidate, which a consumer who asked for a security fix did not ask to be an
early tester for. And it means a rival producer's backpatch, because `zenith` sorts after `osera`
as a string. **Naming our own patch in the constraint does not keep a consumer on it.** Chapter 4
is what happens when two producers patch the same release, and this row is that chapter arriving
early, in the one place the recommendation cannot avoid it.

### How old a version has to be

One more thing decides whether a range reaches a backpatch, and it is not in the version at all.

Yarn Berry has `npmMinimalAgeGate`, which defaults to 1440 minutes: a version the registry dates
inside the last day is quarantined and will not be installed. It is absent from the Yarn Berry 4.5 this suite
first ran against and present in the 4.18 it runs against now. A backpatch exists because a
vulnerability was disclosed, so it is new exactly when it is most needed.

| published minutes ago | npm | pnpm | Yarn Berry |
|---|---|---|---|
| our backpatch, asked for by `~1.4.2-osera-00001` | the backpatch | the backpatch | ❌ nothing installs |
| the maintainer's own `1.4.2`, asked for by `~1.4.1` | `1.4.2` | `1.4.2` | ❌ `1.4.1` |

The second row is the one to read twice, and it is why the maintainer's release is measured here at
all. Yarn does not fail it. Something older satisfies `~1.4.1`, so Yarn quietly installs `1.4.1`,
the vulnerable version, and reports success.

This is not a cost of OSERA's scheme. The gate cannot see a producer token and does not know a
prerelease from a release; it reads a date, and it holds the maintainer's own security release back
exactly as hard as it holds ours. It belongs in this chapter because it puts a floor under how fast
any backpatch reaches a Yarn consumer, and nothing a producer does can lower it.

## Python

PEP 440 keeps a prerelease out of a range unless the range asks for one or nothing else satisfies
it. A local label is not a prerelease, so nothing filters `1.4.1+osera.1` out, and it sorts above
`1.4.1` as a backpatch does on the JVM. The index holds the same history as the npm registry. The
maintainer's releases are on a mirror standing in for PyPI, and the backpatch is on a patch index
merged with the mirror behind one URL:

```
1.4.0   1.4.1   [1.4.1+osera.1]   1.5.0   2.0.0
```

### What a declared requirement resolves to

| declared | resolves to | reaches the backpatch |
|---|---|---|
| `>1.4.1,<1.5` | nothing resolves | ❌ |
| `~=1.4` | `1.5.0` | ❌ |
| `>=1.4,<2` | `1.5.0` | ❌ |
| `>=1.4.1` | `2.0.0` | ❌ |
| (no constraint) | `2.0.0` | ❌ |
| `==1.4.1` | `1.4.1+osera.1` | ✅ |
| `~=1.4.1` | `1.4.1+osera.1` | ✅ |
| `==1.4.*` | `1.4.1+osera.1` | ✅ |
| `~=1.4.0` | `1.4.1+osera.1` | ✅ |
| `>=1.4.1,<1.5` | `1.4.1+osera.1` | ✅ |
| `>1.4.0,<1.5` | `1.4.1+osera.1` | ✅ |
| | | **6 / 11** |

Six of eleven reach the backpatch, in pip, uv, pip-compile and Poetry alike, with no tool involved.
Four of the misses leave `1.4.x` for `1.5.0` or `2.0.0`, the npm caret's answer, and those consumers
never needed a backpatch. The fifth is `>1.4.1,<1.5`, which resolves nothing: PEP 440 does not let
an exclusive `>1.4.1` match a local version of `1.4.1`, so a consumer who asked for anything after
the vulnerable release is refused ours along with it.

**So on Python a remediator rarely has to rewrite a declaration that keeps the consumer on `1.4.x`.**

### Where the backpatch is served from

A patch index can be merged with the mirror behind one URL, added as an extra index beside it, or
made the primary index with the mirror as the extra. The mirror holds `1.4.0` and `1.4.1`, and the
last column and the `==1.4.1` column add `1.4.2`.

| resolver | the patch index is | `==1.4.1` | `~=1.4.1`, before `1.4.2` ships | `~=1.4.1`, once it ships |
|---|---|---|---|---|
| pip | merged with the mirror | ✅ | ✅ | `1.4.2` |
| pip | an extra index | ✅ | ✅ | `1.4.2` |
| pip | the primary index | ✅ | ✅ | `1.4.2` |
| uv | merged with the mirror | ✅ | ✅ | `1.4.2` |
| uv | an extra index | ✅ | ✅ | the backpatch, stuck |
| uv | the primary index | ❌ `1.4.1` | ❌ `1.4.1` | `1.4.2` |
| pip-compile | any of the three | ✅ | ✅ | `1.4.2` |
| Poetry | any of the three | ✅ | ✅ | `1.4.2` |

pip reads every index it is given and takes the highest match, so the layout makes no difference to
it, nor to pip-compile, which resolves through pip, nor to Poetry, which searches every source at
its default priority, `primary`. uv by default stops "at the first index on which a given package is
available", as its [index documentation][uv-indexes] puts it, and it consults the primary index,
which it calls the default, last. With the patch index primary, uv finds the package on the mirror
first and never sees the backpatch. With it extra, uv finds the package on the patch index first and
never sees `1.4.2`, so the consumer stays on our build after the maintainer's fix ships. Merged, uv
behaves as pip does. The backpatch has to be served from the index the consumer already uses, merged
with the mirror, and every table from here on is measured that way.

### Which constraint a remediator should write

Where the declaration does not reach the backpatch, a remediator can write in three places: the
declaration, a constraint (uv's `constraint-dependencies`, or the `-c` file pip and pip-compile
read), which narrows what the graph may resolve to, or uv's `override-dependencies`, which replaces
what every package in the graph asks for and has no equivalent in the other three. Poetry has no
constraint either, so there the constraint is written as a direct dependency on the package, which
narrows the resolution as a constraint does but also adds the package to the graph. In each it can
name the backpatch exactly, write `==1.4.1`, which admits every backpatch of the release and `1.4.1`
itself, or write `~=1.4.1`, which also admits the maintainer's later patches on the line.

On the merged index every one of these we ran, written when two of our backpatches are already
published, reaches the newer one, under all four. They differ once more ships. Each column below
is a uv override written while the index held only our first backpatch, into a project declaring
`~=1.4.0`, and resolved afresh once the index holds more. `constraint-dependencies`, the `-c` file
under pip and pip-compile, and Poetry's direct dependency give the same answers.

| the index also holds | `~=1.4.1` | `==1.4.1` | `==1.4.1+osera.1` |
|---|---|---|---|
| nothing more | the backpatch | the backpatch | the backpatch |
| our own second backpatch | `1.4.1+osera.2` | `1.4.1+osera.2` | the backpatch, stuck |
| the maintainer's `1.4.2` | `1.4.2` | the backpatch, stuck | the backpatch, stuck |
| the maintainer's unreleased `1.4.2rc1` | the backpatch | the backpatch | the backpatch |
| a rival producer's `1.4.1+zenith.1` | `1.4.1+zenith.1` | `1.4.1+zenith.1` | the backpatch |

The exact pin behaves as on npm, and nothing in the table moves it. `==1.4.1` follows our
backpatches and stops there, still holding the consumer on our build after `1.4.2` ships. `~=1.4.1`
takes our second backpatch with nothing rewritten and hands the consumer back to the maintainer when
`1.4.2` ships, which is the case for the tilde on npm, and unlike the tilde it keeps the release
candidate out. It is the range we recommend.

It has three costs. A rival's backpatch of the same release wins whenever its token sorts after
`osera`, as `zenith` does, which chapter 4 takes up. It also admits the vulnerable `1.4.1`, so a
consumer who cannot see the backpatch resolves `1.4.1` and reports success, which is why the index
layout matters. And a lockfile does not move on its own, as the lockfile section below measures.

A transitive dependency decides between a constraint and an override, because the parent that
requires it has a say:

| the parent requires | nothing done | constraint, `~=1.4.1` | constraint, exact | override, `~=1.4.1` | override, exact |
|---|---|---|---|---|---|
| `==1.4.1` | ✅ | ✅ | ✅ | ✅ | ✅ |
| `~=1.4.1` | ✅ | ✅ | ✅ | ✅ | ✅ |
| `===1.4.1` | ❌ `1.4.1` | ❌ `1.4.1` | ❌ nothing resolves | ✅ | ✅ |
| | **2 / 3** | **2 / 3** | **2 / 3** | **3 / 3** | **3 / 3** |

The rows are uv's, and pip and pip-compile give the same answers in the three columns they have. A
constraint can only narrow what the parent allows, and an override replaces the parent's
requirement. Behind `==1.4.1` that makes no difference, because `==1.4.1` matches a local label.
Behind `===1.4.1`, which PEP 440 defines as a plain string comparison, only an override gets there.
**So the remediator should write a uv override of `acme-logger~=1.4.1` in `override-dependencies`.**
It is the mechanism chapter 3's npm section uses to pin a package wherever it appears. pip and
pip-compile have no override, so there it is `~=1.4.1` in a constraints file, which a parent's
`===1.4.1` keeps out.

Poetry agrees on the first two rows and not on the third, for a reason of its own. It rejects
`===1.4.1` in a parent's requirement as invalid, drops that requirement with a warning, and locks
without it, so with nothing done the package is not installed at all, and each of the three direct
dependencies reaches the backpatch. That is a pass only in the sense that the parent's pin was never
applied.

The uv override recommended above is for a lock that holds one version of the package. uv can also lock one version per Python, and there a single override does damage. Here the lock holds `1.4.1` for an older Python and `1.5.0` for the newer ones, both have a backpatch, and the cells are what each Python installs after the override. They are the same whether a parent requires `>=1.4,<2` or pins `===` per Python.

| the override | older Python | newer Python |
|---|---|---|
| `~=1.4.1` | ✅ | ❌ moved down to the `1.4.1` backpatch |
| `~=1.5.0` | ❌ `uv lock` fails | ❌ `uv lock` fails |
| `~=1.5.0`, limited to the newer Pythons | ❌ the package is not installed | ✅ |
| `~=1.4.1` and `~=1.5.0`, each limited to its Pythons | ✅ | ✅ |

In the third row `uv lock` and `uv sync` both succeed, so nothing reports the missing package. **So on a lock split by Python, upgrade the package instead of writing an override, and where a `===` parent leaves no choice, write one override for every Python range in the lock.**

### What a lockfile does

All of that is a fresh resolve. This project was locked on `1.4.1` before the backpatch existed, and
it declares `~=1.4.1`, which admits the backpatch. pip-compile's lockfile is the `requirements.txt`
it writes.

| after the backpatch is published | uv | pip-compile | Poetry |
|---|---|---|---|
| lock again: `uv lock`, `pip-compile`, `poetry lock` | ❌ stays on `1.4.1` | ✅ | ❌ stays on `1.4.1` |
| check the lock: `uv lock --check`, `poetry check --lock` | ❌ passes | has none | ❌ passes |
| upgrade the package: `--upgrade-package`, `-P`, `poetry update --lock` | ✅ | ✅ | ✅ |
| upgrade it, locked on our first backpatch, once the second ships | ✅ | ✅ | ✅ |

uv and Poetry keep what the lockfile holds, and their checks, which are what CI runs to catch a
stale lockfile, report this one as current. pip-compile moves on a plain re-run. We read that as
pip-compile keeping the pins already in `requirements.txt` where it can, and `==1.4.1` matching our
backpatch; under the post-release spelling, which `==1.4.1` does not match, chapter 1 has it staying
on `1.4.1`. Only upgrading the package moves all three.

Writing the remediation moves the lock as well, with one exception. Added after the backpatch was
published, each of uv's three overrides and three constraints took the project to the backpatch on
the next plain lock, and pip-compile, which moves without them, did too. Poetry moved only for the
exact backpatch: a direct dependency on `==1.4.1` or `~=1.4.1` still admits the locked `1.4.1`, and
Poetry keeps it.

pip-compile's lockfile is also a requirements file, and `pip install -r requirements.txt` from one
written before the backpatch installs the backpatch, because the `==1.4.1` it pins matches it. With
hashes it does not: from a hash-pinned `requirements.txt` written before the backpatch, pip installs
`1.4.1`, which we read as pip taking only a file whose hash the lockfile names. Written after the
backpatch, with `--generate-hashes`, the lockfile pins `1.4.1+osera.1`, and `pip install
--require-hashes` installs it.

### Which releases to patch, and for which Pythons

A backpatch that supports fewer Pythons than its release leaves the others vulnerable, mostly without an error. Here `1.4.1` supports every Python, the project declares `~=1.4.1`, and the cell is what gets installed on a Python our backpatch leaves out.

| our backpatch of `1.4.1` has | pip | uv | pip-compile | Poetry |
|---|---|---|---|---|
| the same Pythons and files as `1.4.1` | ✅ | ✅ | ✅ | ✅ |
| a wheel for some Pythons, and a source package | ✅ | ✅ | ✅ | ✅ |
| a narrower `Requires-Python` | ❌ `1.4.1` | ❌ `1.4.1` | ❌ `1.4.1` | ❌ `1.4.1` |
| a wheel for some Pythons, no source package | ❌ `1.4.1` | ❌ `1.4.1` | ❌ `1.4.1` | ❌ install fails |
| its Pythons split over `osera.1` and `osera.2` | ✅ | ✅ | ✅ | ❌ `1.4.1` |

On the Pythons that are covered, Poetry still installs `1.4.1` in the third and last rows, because it picks one version for the whole project, and uv installs `osera.2`, the build meant for the other Pythons, in the last. **So a backpatch keeps its release's `Requires-Python`, dependencies and wheels, and ships a source package if the release did.**

That settles one release. A CVE usually sits in several, and the newest may have dropped a Python that consumers still run. Here `1.4.0`, `1.4.1` and `1.5.0` are all vulnerable and `1.5.0` dropped the older Python. Each project was locked before we published, then upgraded the package and changed nothing else. A check means both the older Python and the newer one got a backpatch. All four tools agree on every row.

| the project | we patch only `1.5.0` | the last release for each Python: `1.4.1`, `1.5.0` | every release in use: also `1.4.0` |
|---|---|---|---|
| declares `>=1.4,<2` | ❌ | ✅ | ✅ |
| declares `~=1.4.0` | ❌ | ✅ | ✅ |
| declares `==1.4.1` | ❌ | ✅ | ✅ |
| declares `==1.4.1` or `==1.5.0`, by Python | ❌ | ✅ | ✅ |
| a parent requires `>=1.4,<2` | ❌ | ✅ | ✅ |
| declares `==1.4.0` | ❌ | ❌ | ✅ |
| a parent requires `==1.4.0` | ❌ | ❌ | ✅ |
| a parent requires `===1.4.1` | ❌ | ❌ | ❌ |
| | **0 / 8** | **5 / 8** | **7 / 8** |

**So the producer patches every vulnerable release a consumer is still on after a normal upgrade: always the last one each supported Python can use, and an older one when a consumer is pinned to it.** The last row needs the uv override above, one for every Python range if the lock is split. Under the post-release spelling the columns are 0, 3 and 3, because `==` does not match it.

Python 2.7 follows the same rule. Here `1.4.1` is the last release for 2.7 and `1.5.0` needs Python 3, and the install runs on a real Python 2.7 with its own pip (20.0.2 for these results). uv, pip-compile and Poetry are not measured there.

| the install on 2.7 asks for | we patch only `1.5.0` | we patch `1.4.1` and `1.5.0` |
|---|---|---|
| `>=1.4,<2` | ❌ `1.4.1` | ✅ |
| `==1.4.1` | ❌ `1.4.1` | ✅ |
| `~=1.4.1` | ❌ `1.4.1` | ✅ |

Nothing warns the consumer in the first column: the install succeeds. Under the post-release spelling `==1.4.1` stays on `1.4.1` in both. These cells are skipped, with a warning, on a machine without Python 2.7.

### How old a version has to be

pip and pip-compile have [`--uploaded-prior-to`][pip-uploaded], uv has
[`exclude-newer`][uv-exclude-newer], and Poetry has [`solver.min-release-age`][poetry-min-age],
counted in whole days. uv's settings reference gives the default as none, pip's documentation gives
no default, and Poetry's gives `0`, so, unlike Yarn Berry's gate, they apply only where someone sets
one. With each set to one day, and the index dating the version in each row to now and everything
else to 2020:

| published minutes ago | pip | uv | pip-compile | Poetry |
|---|---|---|---|---|
| our backpatch, asked for exactly | ❌ nothing resolves | ❌ nothing resolves | ❌ nothing resolves | ❌ nothing resolves |
| the maintainer's `1.4.2`, asked for by `~=1.4.1` | ❌ `1.4.1` | ❌ `1.4.1` | ❌ `1.4.1` | ❌ `1.4.1` |

These are Yarn's two rows, with the backpatch asked for exactly, and they get Yarn's answers.

### What we have not measured

uv's other index strategies, `unsafe-first-match` and `unsafe-best-match`, and `[tool.uv.sources]`,
any of which would change the layout table for a consumer who opts in. `uv pip install`, as distinct
from `uv lock`. A second backpatch published after an override has moved a locked project. An
override against a parent that needs a later release than `~=1.4.1` allows. Poetry's `supplemental`
and `explicit` source priorities. PDM, which this suite does not drive.

[uv-indexes]: https://docs.astral.sh/uv/concepts/indexes/#searching-across-multiple-indexes
[uv-exclude-newer]: https://docs.astral.sh/uv/reference/settings/#exclude-newer
[pip-uploaded]: https://pip.pypa.io/en/stable/cli/pip_install/#cmdoption-uploaded-prior-to
[poetry-min-age]: https://python-poetry.org/docs/configuration/#solvermin-release-age
