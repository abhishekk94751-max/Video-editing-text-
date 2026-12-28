# Architecture and build

- `core/` – pure Kotlin: project model, animation, subtitles, undo, save format. Unit tests in `core/src/test`.
- `app/` – Jetpack Compose UI, `Renderer` (used by both preview and export), Media3 video export.

Modules are split further only when a part grows enough to need it.

Build (JDK 17, Android SDK 35, Gradle 8.11.1): `gradle :core:test :app:assembleDebug`.
GitHub Actions does this on every push and attaches the APK as `TextStudio-debug-apk`.

Dependencies: Kotlin 2.0.21, Android Gradle Plugin 8.7.3, Compose BOM 2024.12.01, Activity Compose 1.9.3,
Lifecycle 2.8.7, Media3 1.5.1, JUnit 4.13.2. Minimum Android 10.

Note: a debug APK from CI is signed with a new key on each run, so installing a newer one needs the old
app removed first, **which deletes saved projects**. A fixed release key (kept in GitHub Secrets) fixes this.
