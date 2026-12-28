# Releases

Releases are automated with [semantic-release](https://github.com/semantic-release/semantic-release).
The workflow runs after the complete Android/JVM build matrix succeeds on `main`.

## Version policy

Conventional Commits determine the next SemVer version:

| Commit | Release | Version effect |
| --- | --- | --- |
| `feat: ...` | minor | `0.1.0` -> `0.2.0` |
| `fix: ...` / `perf: ...` | patch | `0.1.0` -> `0.1.1` |
| `feat!: ...` or a `BREAKING CHANGE:` footer | major | `0.2.0` -> `1.0.0` |
| `docs:`, `chore:`, `ci:`, `test:`, `refactor:` | none | no release |

PR titles are checked with commitlint because squash-merge titles are included in
the release history. Use Conventional Commit titles such as
`feat: add sequence introspection` or `fix(compose): cancel pending input on detach`.

## Initial release

The repository currently has no Git tags or GitHub Releases. The first
semantic-release run therefore analyzes the reachable commit history on
`main` and derives the initial version from its Conventional Commits. Do not
create a synthetic baseline tag or manually choose a version; let the analyzer
calculate the first release.

## Pipeline

1. Pull requests run the existing build, test, coverage, Android, and JVM checks,
   plus commitlint on the PR title.
2. A push to `main` waits for the `build` and `targets` jobs to succeed.
3. semantic-release analyzes commits since the previous release, calculates the
   version, creates an immutable `vX.Y.Z` tag, and publishes a GitHub Release
   with generated notes.
4. The release job verifies both published modules from a clean external
   Android/JVM consumer using JitPack.

No manual version bump or tag creation is needed. The release workflow uses the
repository-scoped `GITHUB_TOKEN` with `contents: write`; no personal token,
JitPack credential, or Maven Central credential is required.

## JitPack coordinates

The repository contains two published Gradle modules:

```kotlin
repositories {
    maven("https://jitpack.io")
}

dependencies {
    implementation("com.github.gazon1.keymap-runtime:keymap-core:<version>")
    implementation("com.github.gazon1.keymap-runtime:keymap-compose:<version>")
}
```

JitPack builds artifacts on demand from the GitHub tag. CI does not upload
artifacts to a separate Maven repository. The `jitpack.yml` build overrides
the Gradle publication group to JitPack's multi-module coordinate namespace
(`com.github.gazon1.keymap-runtime`) only for that build. The repository's
existing Maven Central coordinates (`io.github.gazon1`) are unchanged.

The release workflow resolves both modules from JitPack and compiles a clean
consumer for JVM and Android. If the JitPack build fails, fix the source and
publish a new version; never move or recreate an existing release tag.

Maven Central publication remains a separate process and is not part of this
JitPack release workflow.
