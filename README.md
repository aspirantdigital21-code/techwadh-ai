# Techwadh AI

Native Android app (Kotlin, Android SDK 35, minSdk 26). No WebView or Termux runtime. Personal BYOK access to NVIDIA Nemotron and Tavily, local chat history, manual web search and source links. API keys are encrypted with Android Keystore on the device; never commit them.

## Release policy

GitHub Actions builds release APKs on main or manual dispatch. The first successful signed build and every future build must use the same private signing key and expected certificate SHA-256. Never publish debug-signed or unsigned APKs. Required Actions secrets: ANDROID_KEYSTORE_B64, ANDROID_KEYSTORE_PASSWORD, ANDROID_SIGNING_CERT_SHA256. PKCS12 alias: techwadh. Back up the keystore and password securely outside GitHub. If a secret is absent or the signer changes, CI fails without publishing a release. Release assets include APK and SHA256SUMS. Verify both hash and signing certificate before installing.

## Major UI update
Native light saffron, cream and warm-white UI. Multi-chat migration, local incognito, chat search, edit/retry, native Markdown/table rendering, simple code highlighting and copy, source cards, streaming, stop, search modes, model ID settings, TTS/dictation, notification-backed foreground processing. Token usage uses provider data if returned, otherwise an explicitly labeled rough estimate. Automatic search uses local keyword rules. Android restrictions still apply; no guarantee after force stop or shutdown. API provider requests are not local-only.
