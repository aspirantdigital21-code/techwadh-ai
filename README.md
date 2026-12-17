# Techwadh AI

Native Android app (Kotlin, Android SDK 35, minSdk 26). No WebView or Termux runtime. Personal BYOK access to NVIDIA Nemotron and Tavily, local chat history, manual web search and source links. API keys are encrypted with Android Keystore on the device; never commit them.

## Release policy

GitHub Actions builds release APKs on main or manual dispatch. The first successful signed build and every future build must use the same private signing key and expected certificate SHA-256. Never publish debug-signed or unsigned APKs. Required Actions secrets: ANDROID_KEYSTORE_B64, ANDROID_KEYSTORE_PASSWORD, ANDROID_SIGNING_CERT_SHA256. PKCS12 alias: techwadh. Back up the keystore and password securely outside GitHub. If a secret is absent or the signer changes, CI fails without publishing a release. Release assets include APK and SHA256SUMS. Verify both hash and signing certificate before installing.

## Light Saffron

The UI uses native Kotlin views, AndroidX DrawerLayout, RecyclerView, Material bottom sheets and Markwon. The default model is `nvidia/nemotron-3-ultra-550b-a55b`. The composer offers Fast and Deep Think for this model. Custom NVIDIA chat models retain their catalog IDs. The web search control supports automatic keyword matching, always on and off.

History stays in the existing private `local` preferences. The app reads `chats_v1` and falls back to the original `history` array. New messages record a timestamp. Undated conversations stay in their own group until the next prompt. Incognito messages and composer drafts live in memory. Switching away from incognito ends the session. Providers still receive requests, and sharing, speech, clipboard or file export can put content outside the app.

## Local verification

Use Gradle 8.9, JDK 17 or 21, Android SDK 35 and the Android Gradle Plugin's required build tools. Run the following from the repository root.

```sh
gradle :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:testReleaseUnitTest
```

The API 35 Robolectric tests use local sample responses and do not need keys. ScreenRenderTest draws native Android views to `app/build/reports/native-views/` using synthetic conversations. These renders exclude the device, keyboard and system chrome. The model sheet capture contains its own window only.

Before distribution, check an upgrade from the installed signed release on a physical phone. Confirm keys and chats survive, verify live NVIDIA and Tavily calls, test notification actions while minimized, and check voice services, routing, accessibility and animation performance with the device keyboard. Force-stop or shutdown can interrupt work.
