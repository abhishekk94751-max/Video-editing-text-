# Architecture and build

- `core/` – pure Kotlin: project model, animation, subtitles, undo, save format. Unit tests in `core/src/test`.
- `app/` – Jetpack Compose UI, `Renderer` (used by both preview and export), Media3 video export.

Modules are split further only when a part grows enough to need it.

Build (JDK 17, Android SDK 35, Gradle 8.11.1): `gradle :core:test :app:assembleRelease`.
GitHub Actions does this on every push and publishes it (see Updates).

Dependencies: Kotlin 2.0.21, Android Gradle Plugin 8.7.3, Compose BOM 2024.12.01, Activity Compose 1.9.3,
Lifecycle 2.8.7, Media3 1.5.1, JUnit 4.13.2. Minimum Android 10.

## Updates

Every push to `main` or `text-studio-v1` publishes a signed APK as a GitHub Release, once these two
repository secrets exist: `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD`. Other branches and pull requests
are built with a throwaway key and cannot publish. The app checks the latest release and offers to
download it; an automatic check is reused for 6 hours, the button always asks again. Keep a private copy
of the key: if it is lost, updates can no longer install over the old app.

## Shrinking

Release builds use R8 and resource shrinking. Enum names are stored in project files, so
`app/proguard-rules.pro` keeps them. The mapping file for reading crash reports is in the build artifact.

## Damaged project files

Invalid values are replaced or limited to a safe range, and the original is first copied to
`<id>.tsp.<number>.bak`. A file that cannot be read at all, or was made by a newer version, is left untouched.
