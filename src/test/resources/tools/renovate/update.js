// Runs Renovate over a directory of build files and leaves its updates in place.
//
// Renovate's own `local` platform deliberately does not write anything back — its commitAndPush is
// a no-op — so this drives the layers underneath it instead: the manager that extracts
// dependencies, the lookup worker that decides what each one should become, and the manager's
// updateDependency that rewrites the declaration. That is the same code a Renovate PR comes from.
//
// Reads a JSON request on stdin. Writes nothing of consequence to stdout; the answer is the
// contents of the files themselves.

const fs = require('node:fs');
const path = require('node:path');

const req = (module) => require(path.join(process.env.RENOVATE_HOME, 'node_modules/renovate/dist', module));

async function main() {
  const request = JSON.parse(fs.readFileSync(0, 'utf8'));

  // binarySource 'global' runs whatever lock tool is on the PATH this script was given, rather
  // than having Renovate download its own.
  req('config/global').GlobalConfig.set({ localDir: request.dir, cacheDir: request.cacheDir,
    binarySource: 'global', customEnvVariables: request.childEnv ?? {} });
  const manager = req(`modules/manager/${request.manager}/index.js`);
  const { lookupUpdates } = req('workers/repository/process/lookup/index.js');
  const { doAutoReplace } = req('workers/repository/update/branch/auto-replace.js');

  const log = [];
  for (const target of request.targets) {
    // Positions are recorded against the text as extracted, so anything already rewritten has to
    // be extracted again before the next target is applied.
    for (const packageFile of await extract(manager, request)) {
      for (const [depIndex, dep] of (packageFile.deps ?? []).entries()) {
        if ((dep.packageName ?? dep.depName) !== target.packageName) {
          continue;
        }
        // lookupUpdates is called directly, below the layer that applies Renovate's default
        // config, so a default only applies here if it is passed. This script therefore holds no
        // configuration of its own: every option comes from the column, which is the only way a
        // column claiming to represent Renovate's shipped defaults can be checked against them.
        const lookup = await lookupUpdates({
          ...dep,
          packageName: target.packageName,
          versioning: request.versioning,
          allowedVersions: target.allowedVersions,
          // Without registryUrls the manager's own, such as uv's [[tool.uv.index]], stand.
          ...(request.registryUrls ? { registryUrls: request.registryUrls } : {}),
          ...request.lookup,
        }).then(unwrap);

        // Renovate opens a pull request per update, so a lookup can return several. This applies
        // the first and records them all, because what decides a cell is whether any of them got there.
        const update = (lookup.updates ?? [])[0];
        const entry = { file: packageFile.packageFile, dep: target.packageName, skipReason: lookup.skipReason,
          update, offered: (lookup.updates ?? []).map((u) => ({ type: u.updateType, newValue: u.newValue })),
          dependency: dep };
        log.push(entry);
        if (!update) {
          continue;
        }
        const file = path.join(request.dir, packageFile.packageFile);
        const fileContent = fs.readFileSync(file, 'utf8');
        const upgrade = { ...dep, ...update, manager: request.manager, packageFile: packageFile.packageFile, depIndex };
        // Managers without updateDependency, such as pep621, are updated by Renovate's auto-replace.
        const updated = manager.updateDependency
          ? manager.updateDependency({ fileContent, upgrade: { ...dep, newValue: update.newValue, newVersion: update.newVersion } })
          : await doAutoReplace(upgrade, fileContent, false);
        entry.written = Boolean(updated) && updated !== fileContent;
        if (updated) {
          fs.writeFileSync(file, updated);
        }
        if (request.updateArtifacts && manager.updateArtifacts) {
          // An in-range lock update leaves the declaration as it was, so this runs either way.
          const artifacts = await manager.updateArtifacts({
            packageFileName: packageFile.packageFile,
            updatedDeps: [upgrade],
            newPackageFileContent: updated || fileContent,
            config: { ...request.lookup, updateType: update.updateType },
          });
          entry.artifacts = (artifacts ?? []).map((a) => ({ file: a.file?.path }));
          for (const artifact of artifacts ?? []) {
            // Left unreported, a lock tool that broke would read as Renovate declining the version.
            if (artifact.artifactError) {
              throw new Error(`Updating the lock failed: ${JSON.stringify(artifact.artifactError)}`);
            }
            if (artifact.file?.type === 'addition') {
              fs.writeFileSync(path.join(request.dir, artifact.file.path), artifact.file.contents);
            }
          }
        }
      }
    }
  }
  process.stdout.write(JSON.stringify(log));
}

async function extract(manager, request) {
  if (manager.extractAllPackageFiles) {
    return (await manager.extractAllPackageFiles({}, request.files)) ?? [];
  }
  const packageFiles = [];
  for (const packageFile of request.files) {
    const extracted = await manager.extractPackageFile(fs.readFileSync(path.join(request.dir, packageFile), 'utf8'), packageFile, {});
    if (extracted) {
      packageFiles.push({ ...extracted, packageFile });
    }
  }
  return packageFiles;
}

function unwrap(result) {
  return typeof result?.unwrapOrThrow === 'function' ? result.unwrapOrThrow() : result;
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
