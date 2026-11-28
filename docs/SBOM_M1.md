# SBOM — deep memory M1 (partial, declared and binary-observed)

Scope: components that store or protect the archive. Built from the APK of run 46184154331 (APK SHA-256 66926c37ea502b491c9467a47fa24c3269d9dcd6ab92fdda75f2bfdff6caf62d).
Status: PARTIAL. Transitive Java dependencies were NOT enumerated (needs a Gradle dependency report on CI; not done).

| Component | Version | Where it comes from | Observed in binary | Licence (as published) | Known advisory status |
|---|---|---|---|---|---|
| net.zetetic:sqlcipher-android | 4.16.0 | build.gradle.kts | version string "4.16.0" in libsqlcipher.so (all 4 ABIs) | BSD-style (Zetetic) | CVE-2026-51936: vendor says affected (see below) |
| SQLCipher crypto provider | embedded LibTomCrypt | inside libsqlcipher.so | LibTomCrypt paths present; no OpenSSL strings; no libcrypto NEEDED | — | No OpenSSL CVEs apply to this binary (based on the binary, not on a search) |
| SQLite core inside SQLCipher | string "3.53.1" seen | inside libsqlcipher.so | string present, NOT yet confirmed at runtime | public domain | UNVERIFIED: confirm with `select sqlite_version()` on device |
| androidx.sqlite | 2.7.0 | build.gradle.kts | Java side | Apache-2.0 | not checked |
| Android platform SQLite | device | Android 15 | — | — | not checked |

## Advisory result
- CVE-2026-51936 (CWE-89, sqlcipher_export): Zetetic's 4.19.0 release notes state the fixes apply to "SQLCipher 4.18.0 and earlier". Mend's database lists 4.16.0 as the fix. The vendor statement is the primary source and is preferred. Result: AFFECTED per vendor. RELEASE BLOCKER until 4.19.0 is adopted or the owner accepts the risk in writing.
- Reachability: the symbol sqlcipher_export is present in the binary. App code does not call it (grep of app/src/main). This lowers the risk but does not make the component SAFE.

## Upgrade feasibility (plan only, NOT executed)
- SQLCipher 4.19.0 needs compileSdk 37 (confirmed earlier from the CI error for 4.18.0/4.19.0).
- The project uses Android Gradle Plugin 8.7.3 and Kotlin 2.0.21 (app/build and settings).
- Android Gradle Plugin 9.3 supports API 37 and requires Gradle 9.5 (source: developer.android.com AGP 9.3.0 release notes). The compatibility table gives AGP 9.2 needs Gradle 9.4.1.
- So the upgrade is a major build migration: AGP 8.7.3 → 9.3.x, Gradle 8.x → 9.5, Kotlin plugin and kapt/compose plugin compatibility, JDK version check, and a CI run. targetSdk 34 and minSdk 26 stay unchanged.
- Rollback: keep the current branch tag; the migration lives on its own branch and is merged only after owner approval.
- Decision needed from the owner: approve the build migration (or accept the CVE risk in writing as a Release Blocker exception).
