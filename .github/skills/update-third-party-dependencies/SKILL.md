---
description: 'Audit and update stable third-party dependencies, Maven plugins, wrappers, site tooling, and GitHub Actions in the Joy of Coding repository.'
---

# Update third-party dependencies

Use this skill when asked to audit or update third-party dependencies and build
tooling in `JoyOfCodingPDX/JoyOfCoding`. It is an interactive maintenance
workflow: inspect first, present a proposed change set, and require explicit
confirmation before editing. Do not commit changes, run Maven validation, or
modify unrelated files.

## Safety and scope

- Work from the repository root.
- Preserve unrelated working-tree changes, including untracked files.
- Never update to a milestone, alpha, beta, release candidate, or snapshot.
- Do not trust a metadata `<latest>` or `<release>` value without inspecting
  the version string itself.
- Do not update Maven 4 prereleases when selecting a stable Maven 3 wrapper.
- Do not update project-owned snapshot versions.
- Do not broadly replace version strings; update the POM or descriptor that
  declares the dependency or plugin.
- Ask before making edits, and show the proposed files and version changes.
- Do not run `verify`, `test`, `site`, `package`, or other Maven validation
  commands. The developer runs Maven validation separately.

## Initial inspection

1. Read `.github/copilot-instructions.md` and any applicable repository
   instructions.
2. Record the current branch and worktree status. Do not clean, reset, stash,
   or overwrite existing changes.
3. If the user has not explicitly authorized running Maven commands, ask them
   to run and provide:

   ```sh
   ./mvnw --batch-mode versions:display-dependency-updates
   ./mvnw --batch-mode versions:display-plugin-updates
   ```

   These reports are discovery only, not validation.
4. Inventory version declarations in tracked POMs while excluding `target/`.
   Include:
   - root `pom.xml`;
   - module POMs;
   - POMs under `projects-parent`;
   - archetype templates under
     `projects-parent/archetypes-parent/*/src/main/resources/archetype-resources`.

## Classify candidates

For every candidate, record its group, artifact, current version, proposed
version, declaring file, and classification:

- stable patch/minor update;
- stable major or compatibility-sensitive update; or
- excluded prerelease.

For candidates that look unusual or have ambiguous metadata, fetch the
artifact's Maven Central `maven-metadata.xml` and inspect the available
versions. Never use a prerelease just because it appears in `<release>`.
Present excluded prereleases separately so the user can see what was
intentionally left unchanged.

## Apply confirmed POM updates

After confirmation:

1. Update shared dependency and plugin properties in the root POM.
2. Update direct versions in the POM that declares them.
3. Inspect and update independently versioned archetype-template POMs.
4. Keep related plugin families synchronized, such as Surefire,
   Failsafe, and Surefire Report.
5. Do not change versions that were not in the confirmed change set.

Use a precise patch and preserve formatting. Then run only non-Maven checks:

```sh
git diff --check
git diff --stat
git status --short
```

Report the updated files, old and new versions, excluded prereleases, and any
unresolved candidates. Stop and let the user run Maven validation.

## Audit Maven Site Skin

Check Maven Central metadata for `org.apache.maven.skins:maven-fluido-skin`.
Select the newest stable release, not a milestone or other prerelease. Compare
the selected version with all of these files:

- `src/site/site.xml`;
- every reference project's `src/site/site.xml`;
- every archetype template's
  `src/main/resources/archetype-resources/src/site/site.xml`.

If a change is confirmed, update every occurrence consistently. Do not run the
Maven site build; report the commands the user should run.

## Audit Maven wrappers

Inspect every tracked `maven-wrapper.properties`, excluding generated
directories. Fetch Maven metadata and select the newest stable `3.9.x` release;
ignore Maven 4 prereleases even if they are metadata `<latest>` or `<release>`.
Ensure every wrapper's `distributionUrl` uses the same selected version.
Do not run `./mvnw --version`; report it as a user-run validation command.

## Audit GitHub Actions

Inspect every workflow under `.github/workflows` and enumerate each `uses:`
reference. For each action:

1. Check the upstream repository's stable major tag and confirm that the tag
   exists.
2. Keep all references to the same action on the same stable major tag.
3. Do not replace a stable major tag with a prerelease or arbitrary development
   branch.
4. Check that the Java matrix remains aligned with the repository's supported
   Java versions and that `actions/setup-java` is used consistently.
5. Parse all workflow YAML files after any edit.

Do not change workflow behavior outside action-version or explicitly requested
Java-matrix updates. Report pre-existing workflow issues separately rather
than silently expanding scope.

## Completion

Do not commit. Do not run Maven validation. Finish with:

- a concise summary of edits, or an explicit statement that no edits were
  needed;
- excluded prerelease candidates;
- files changed;
- non-Maven checks performed; and
- the exact Maven commands the user should run to validate the changes.
