# Architecture and build

- `core/` – pure Kotlin: project model, animation, subtitles, undo, save format. Unit tests in `core/src/test`.
- `app/` – Jetpack Compose UI, `Renderer` (used by both preview and export), Media3 video export.

Modules are split further only when a part grows enough to need it.

Build (JDK 17, Android SDK 36, Gradle 8.14.9):
`gradle :core:test :app:lintGithubRelease :app:lintPlayRelease :app:assembleGithubRelease :app:bundlePlayRelease`.
GitHub Actions does this on every push, then checks permissions, exported components, 16 KB page alignment
and dependency vulnerabilities. See [PLAY-STORE.md](PLAY-STORE.md) and [PRIVACY.md](PRIVACY.md).

Dependencies: Kotlin 2.2.21, Android Gradle Plugin 8.13.2, Compose BOM 2026.04.01, Activity Compose 1.12.4,
Lifecycle 2.10.0, Media3 1.9.5, Guava 33.7.2 (pinned for a security fix), JUnit 4.13.2.
Minimum Android 10, target Android 16 (API 36).

## Updates

Only the `github` build checks for updates. Every push to `main` or `text-studio-v1` publishes its signed APK as a GitHub Release, once these two
repository secrets exist: `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD`. Other branches and pull requests
are built with a throwaway key and cannot publish. The app checks the latest release and offers to
download it; an automatic check is reused for 6 hours, the button always asks again. Keep a private copy
of the key: if it is lost, updates can no longer install over the old app.

## Shrinking

Release builds use R8 and resource shrinking. Enum names are stored in project files, so
`app/proguard-rules.pro` keeps them. The mapping file for reading crash reports is in the build artifact.

## Project size limit

A project file may be at most 32 MiB (`ProjectFiles.MAX_BYTES`), for saving and opening alike. A change
that would go over it is refused with a message, and a saved file over it is listed with a notice and
left untouched. A Hindi letter takes 9 bytes in the file, so the largest subtitle import (2,000,000
characters) needs about 18 MB plus a few hundred bytes per cue.

## Video export

Each export has its own working files and cancel flag (`ExportJobs`). The result stays hidden from other
apps until it is completely copied, and Cancel works until success is reported.

## Damaged project files

Invalid values are replaced or limited to a safe range, and the original is first copied to
`<id>.tsp.<number>.bak`. A file that cannot be read at all, or was made by a newer version, is left untouched.
