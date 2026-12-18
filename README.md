# Techwadh AI

Native Android app (Kotlin, Android SDK 35, minSdk 26). No WebView or Termux runtime. Personal BYOK access to NVIDIA Nemotron and Tavily, local chat history, manual web search and source links. API keys are encrypted with Android Keystore on the device; never commit them.

## Release policy

GitHub Actions builds release APKs on main or manual dispatch. The first successful signed build and every future build must use the same private signing key and expected certificate SHA-256. Never publish debug-signed or unsigned APKs. Required Actions secrets: ANDROID_KEYSTORE_B64, ANDROID_KEYSTORE_PASSWORD, ANDROID_SIGNING_CERT_SHA256. PKCS12 alias: techwadh. Back up the keystore and password securely outside GitHub. If a secret is absent or the signer changes, CI fails without publishing a release. Release assets include APK and SHA256SUMS. Verify both hash and signing certificate before installing.

## Light Saffron

The UI uses native Kotlin views, AndroidX DrawerLayout, RecyclerView, Material bottom sheets and Markwon. The default model is `nvidia/nemotron-3-ultra-550b-a55b`. The composer offers Fast and Deep Think for this model. Custom NVIDIA chat models retain their catalog IDs. The web search control supports automatic keyword matching, always on and off.

## Local candidate after Build 7

Room, SQLite FTS4 and SQLCipher replace preference-based conversation storage. On first launch the app verifies and commits the selected legacy history before removing the old fields. Regular drafts are saved locally and active streams periodically checkpoint their text. Incognito remains in memory only. Provider requests, voice services and explicit sharing can transmit content outside the app.

- Use the drawer to switch between running chats, manage projects and review active jobs. The default is two simultaneous conversations.
- Open the composer tools for Search On, research depth, document import and transcript search. Extra searches consume quota. Users control optional NVIDIA planning, fallback, titles and memory retrieval in Settings.
- Message options include branch, priority, remembered excerpts, alternatives and answer export. Backup files are plaintext and should be stored in a protected location.

Review [the acceptance matrix](CHECKLIST.md) and [verification and migration notes](VERIFICATION.md) before using real data. Android encryption, signed upgrades, provider behavior and device performance still need validation.

## Local verification

Use Gradle 8.9, JDK 17 or 21, Android SDK 35 and the Android Gradle Plugin's required build tools. Run the following from the repository root.

```sh
gradle :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease -PciVersionCode=8
```

The API 35 Robolectric tests use local sample responses and do not need keys. ScreenRenderTest draws native Android views to `app/build/reports/native-views/` using synthetic conversations. These renders exclude the device, keyboard and system chrome. The model sheet capture contains its own window only.

Before distribution, check an upgrade from the installed signed release on a physical phone. Confirm keys and chats survive, verify live NVIDIA and Tavily calls, test notification actions while minimized, and check voice services, routing, accessibility and animation performance with the device keyboard. Force-stop or shutdown can interrupt work.
