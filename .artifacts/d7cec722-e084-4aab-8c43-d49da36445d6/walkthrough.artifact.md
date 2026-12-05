# Walkthrough - WallPanel-Nebula Refactor & Upgrades

Here is a summary of the accomplishments completed for the **WallPanel-Nebula** project:

## 1. Package & Namespace Refactoring
- Migrated project package and namespace to `org.shanetwork.wallpanel_nebula`.
- Updated all manifests, layout references, navigation graphs, preference XMLs, DI modules, and Kotlin/Java sources accordingly.

## 2. Gradle & AGP Upgrade
- Upgraded Gradle wrapper to version **9.9.3** and Android Gradle Plugin (AGP) to **9.5.3**.
- Integrated KSP (`com.google.devtools.ksp:2.0.21-1.0.25`) for annotation processing (Dagger).
- Removed deprecated multidex dependency (`androidx.multidex:multidex:2.0.1`) and `multiDexEnabled` as minSdk >= 21.

## 3. Settings & MQTT Enhancements
- Implemented **Disable Notifications** app setting (`pref_key_setting_app_disable_notifications`) and guard points in notification helpers.
- Implemented comprehensive JSON settings export (`exportAll` / `getJson`) and remote update handler (`config/set` & `config/set/result`).

## 4. Test-Gated Publishing Script (`publish.ps1`)
- Created `publish.ps1` to automatically:
  1. Run unit tests (`./gradlew :WallPanel-Nebula:testDevDebugUnitTest`) ensuring test gating.
  2. Bump build number / version code.
  3. Build release APK (`./gradlew :WallPanel-Nebula:assembleRelease`).
  4. Upload and publish the resulting APK to the local tablet API endpoint.

## 5. Verification Results
- **Unit Tests:** 291 passed successfully (`:WallPanel-Nebula:testDevDebugUnitTest`).
- **Builds:** Clean debug and release APK assembly succeeds.
