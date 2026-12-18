# Techwadh AI local verification record

## Scope and platform

Based on Build 7, commit d2a993c5f465aa7313d4cad425c03ab7118f3039. This is an uncommitted workspace update. Version code 8 is a local verification input. CI still uses GITHUB_RUN_NUMBER.

- Linux x86_64, Temurin 17, Gradle 8.9, AGP 8.7.3, Kotlin 2.0.21, Android SDK 35, minSdk 26. Robolectric 4.14.1 on API 35. No /dev/kvm or connected Android device. No user keys or live provider calls.
- Room 2.7.2 plus kapt, kotlinx-coroutines-android 1.9.0 and SQLCipher for Android 4.12.0. The initially evaluated SQLCipher 4.19.1 requires compile SDK 36. The compiled version embeds native libraries and increases APK size. Evaluate upstream security changes before distribution. Room schema is checked into the source tree under app/schemas. Kapt uses its 1.9 stub generator with Kotlin 2.0. The toolchain still emits deprecation and processor warnings.
- Reference material consulted includes [Room release notes](https://developer.android.com/jetpack/androidx/releases/room), [SQLCipher for Android](https://github.com/sqlcipher/sqlcipher-android), the [NVIDIA Ultra model page](https://build.nvidia.com/nvidia/nemotron-3-ultra-550b-a55b/modelcard) and [Tavily Search](https://docs.tavily.com/documentation/api-reference/endpoint/search). No new model-specific parameters were added. A public catalog documentation URL returned 404. Custom IDs are user-entered and can be tested in Settings.
- Included third-party notices are in app/src/main/assets/licenses. This is a direct dependency review. It does not certify the entire transitive dependency graph.

## Design and operational limits

The native view stack remains in place. MainActivity orchestrates the screen. Feature files own settings, navigation, messages, voice, workspaces and the system document picker. ChatStore coordinates main-thread UI snapshots and serialized Room writes. Vault and ArchiveStore own database access. ProviderEngine performs provider I/O, Stream decodes events and Intelligence selects history. ChatService schedules independent jobs on IO coroutines. ChatRuntime tracks queued work on the main thread. A running activity samples only the selected active job. Implicit retries are disabled by default.

Regular chats, message metadata and citations, user memories, project details, extracted document passages, drafts, search index and pending checkpoints live in one encrypted database on Android. SQLCipher uses a random database secret wrapped by Android Keystore AES-GCM. The existing credential alias, ciphertext layout and preference names remain unchanged. SharedPreferences still holds settings including instructions. The database and preferences are excluded from backup. No telemetry was added. App-level clipboard sensitivity is a hint to Android. It cannot guarantee erasure.

Search and memory have privacy implications. NVIDIA receives the selected conversation context and relevant attachment passages. Tavily receives requested queries, including relevant prior wording for follow-ups. Optional AI planning, title generation, external speech services, memory retrieval, fallback and retries have distinct controls. Incognito does not create Room entries, FTS rows, checkpoints, saved drafts, cache entries or memories. Explicit copying, exporting and sharing leave the app. The drawer can display saved chat titles during incognito. The provider may retain requests.

The app treats documents and web results as untrusted text, validates HTTP(S) links and only renders allowlisted card fields. This reduces injection risk without guaranteeing model compliance. Numeric citation checks verify an index into the returned set. They do not establish truth or entailment. Retrieved publication dates are not event dates. Domain and freshness scores are heuristics.

## Migration and rollback

1. Before a staged upgrade, export important Build 7 conversations to a protected destination. Never clear app storage or uninstall as a migration step. Android Keystore keys are installation-bound.
2. Migration parses the existing chats_v1 array, or original history if v1 is absent. Build 7 kept stale history after conversion. Selecting v1 as authoritative prevents resurrecting deleted items. Both are never merged blindly. A duplicate ID, missing required field or malformed array aborts the transaction. Each message and its metadata and references are read back before recording the marker. Legacy preference fields are removed only after commit. A crash after commit reuses the marker.
3. On an opening failure, stop and preserve the encrypted database, wrapped database key, Android Keystore and existing preferences. Fix forward with the same package, signing key, database alias and a higher version. There is no destructive migration fallback. A lost Keystore key cannot be recovered by the app. Native corruption behavior still requires a device drill.
4. After successful cleanup, Build 7 cannot read Room data. Never install a lower-code build over the upgrade. A rollback must ship a higher-code compatibility build retaining this database reader, or a separately verified reverse converter. JSON export/import is a portable chat copy with a 2 MB import bound. It is not full device recovery. Project instructions, files and memories in a project export are not restored by the chat importer.
5. To verify before distribution, sideload a privately signed candidate over a seeded Build 7 test installation. Check history, credential access, private-chat exclusion, process death during migration, draft recovery, SQLCipher database and journal confidentiality, FTS deletion, Android foreground service limits, Android 26/35, notification routing, accessibility and real network failures. CI publishing requires separate explicit authorization. Do not infer that an unsigned local build can upgrade Build 7.

## Release safeguards

The workflow retains push-to-main and manual triggers, alias, signing secrets and pinned digest comparison. It adds both lint and test variants before signing, report collection, 16 KB zip alignment and checksum validation. The workflow itself has not been triggered. The signing key and secrets are unavailable locally. A test passing on this host cannot establish certificate compatibility of a future signed binary. No unsigned release or debug APK is included in the deliverables.

## Local results

Gradle 8.9 finished the combined verification invocation in 1 minute 50 seconds. Both assemble tasks succeeded. Debug and release each passed the same 29 tests with no failures or skips. Lint found zero errors with five debug warnings and three release warnings. The reports identify dependency upgrade suggestions, kapt/KSP advice and an API-specific backup attribute. Earlier iterations hit an SDK 36 dependency, a missing JDK tool and PDF API lint errors. The final run used the installed SDK, full JDK 17 and offline cached dependencies. No TLS checks were disabled.

The final synthetic in-memory Room run inserted 20,000 short messages into 1,000 conversations in 2,030 ms. Median full-text lookup across 31 exact queries was 295 microseconds and p95 was 1,602 microseconds. This measures a single transaction using unencrypted Robolectric SQLite. SQLCipher on flash, hydration, Room invalidation, UI search, Android frame times and provider latency will differ. This is not an end-to-end response-time claim.

Android Build Tools 35 verified 16 KiB ZIP alignment of the local unsigned package com.techwadh.ai, 0.1.8 (8), 28,872,673 bytes. Its local SHA-256 was checked after packaging and is recorded in artifacts.txt. That checksum will change after signing. The published Build 7 signing certificate digest was rechecked separately. CI configuration parsed locally. No new signing operation ran.

The 12 images in the review bundle are Android views drawn through Robolectric native graphics from synthetic tests, including test conversations and simulated streaming. Android windows such as sheets are rendered separately without the underlying activity. No phone screenshots or live search results are represented.

## Changes by area

- Database.kt, ArchiveStore.kt, ChatStore.kt and the Room schema cover migration, encrypted storage setup, draft persistence, FTS, pending records, notes and projects. Credentials.kt keeps the Build 7 key format.
- ChatService.kt coordinates the worker queue, per-chat notification actions and checkpoints. ProviderEngine.kt, Intelligence.kt, ResearchCache.kt and Stream.kt handle routing, HTTP, evidence, context and decoding.
- MainActivity.kt, SaffronActivity.kt, RichText.kt and the feature package split screen logic and add workspace, file, document, speech, rendering, settings and interactive answer support.
- Build configuration adds Room, SQLCipher and coroutines. Backup exclusions, license assets, workflow gates and local test coverage are included. The QA bundle contains a per-file diff summary.

The release decision remains on hold until the device and signed upgrade risks above are resolved. The requirement matrix describes partial implementation and open features individually.
