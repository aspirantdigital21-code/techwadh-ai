# Build 7 audit and release gates

Baseline d2a993c matches origin/main. Reviewed the 37 tracked files including Android resources, tests and release workflow. The existing checkout had no local changes.

- Storage rewrites the entire history, drops malformed legacy input on fallback, keeps obsolete history and cannot restore drafts after process death.
- A single active job and a single service notification block switching. Delayed cancellation may target a later job. Partial responses exist only in memory.
- Both layers truncate context. Keyword search lacks follow-up resolution. Source IDs are bound without checking unsupported citations. Input and evidence compete for unbounded space.
- SSE assumes one JSON object per line and accepts unrecognized terminal reasons. No wall-clock deadline or rate-limit scheduling.
- UI refreshes the list on every completion, renders a raw stream and scans every conversation on each keystroke. Voice and file activities use legacy callbacks. Physical accessibility and performance need device evidence.
- Build 7 uses AndroidX, HTTPS and an AES-GCM Keystore alias. The workflow signs only on main with a pinned certificate but omits lint. Preserve package and signing identity.

## Requirement matrix

T means implemented and tested within the stated scope. P means implemented but not fully tested. B means blocked by external infrastructure or authorization. N means not applicable with a stated reason. Open explicitly identifies work that is absent, even when adjacent parts of a requirement pass. See VERIFICATION.md for the environment, hazards and rollback procedure.

| # | Status | Evidence, boundaries and remaining work |
|---|---|---|
| 1 | P | Local native implementation and evidence. Product quality parity with other assistants has not been established. |
| 2 | T | Clean starting worktree and remote main matched d2a993c. No intervening commits at audit. |
| 3 | T / B | Native Kotlin views, Light Saffron, package, provider endpoints and AES alias retained. Signed upgrade requires CI and a device. |
| 4 | T / P | Baseline review above. Tests exercise discovered race, storage, routing and SSE cases. Device-only risks remain. |
| 5 | P | Core, engine and feature source groups, serial repository access, coroutine scope ownership and extracted UI components. MainActivity still coordinates views. Active UI uses timed sampling, not a fully reactive architecture. |
| 6 | T / P | Generated Room schema, indexed threads, turns, sources, notes, drafts, projects, pending jobs, metadata and FTS4. Real Room tested with in-memory and file fixtures. SQLCipher and wrapped key require Android verification. Startup reads pages but materializes the whole archive. Native corruption recovery drill open. |
| 7 | T / B | EngineTest covers both legacy shapes with ChatUiTest, repeated import, duplicate/malformed input, cleanup, pending checkpoint recovery and rollback. Prior signed binary upgrade not tested. Valid v1 supersedes stale history. |
| 8 | T / P | Local estimated budget, output reserve, priority flags, earlier relevant excerpts, prompt limits and context metadata. Excerpts are extractive. Persistent incremental summaries and exact provider tokenization are open. |
| 9 | T / P | Explicit personal and project memories, edit/delete/review/export, optional same-scope FTS retrieval. Incognito skips retrieval and retention. Memory thresholds and UI workflows need user testing. No embedding dependency. |
| 10 | P | Local complexity, user overrides, opt-in structured search planning, budgeted history and evidence, card validation. No change to model weights. |
| 11 | T / P | Ultra-specific enable_thinking checked against documentation. Mock payloads verify custom IDs exclude that field. Configurable 404-only fallback, connection test, local ceilings, temperature and output settings. Catalog discovery and automated capability probes open. No unverified context-size claim. |
| 12 | T / P | Local multilingual rules, follow-up query context, explicit modes and optional NVIDIA planning for complex requests. No independent query-history manager. Search requests are counted, not individually logged. |
| 13 | P | Concurrent first pair, normalized URL deduplication, relevance, domain and date heuristics, raw content via Tavily search, short scoped cache, evidence bounds and follow-ups. Independent ownership and event dates cannot be inferred reliably from domains. |
| 14 | P | Search On supports Quick, Standard and Deep with 1/3/5 upper bounds, genuine activity, optional plan, domain-diversity follow-ups, source comparison instructions, deadline, cancellation, partial output and answer export. No separate verified contradiction or semantic gap-analysis pass. Live quota and latency untested. |
| 15 | T / P | Native inline ID links, expanded source metadata and excerpts, duplicate filtering, missing and out-of-range warnings. No automatic proof of claim support. |
| 16 | T / P | Service test sends three independent chats, verifies FIFO admission at two, duplicate suppression and response ownership. Separate cancellation unit test. Active deletion blocked. Incognito must finish before leaving. Global adaptive provider throttling open. |
| 17 | T / P | Frame decoding, UTF-8, multiline, duplicate event IDs, content-only deltas, malformed data, usage, terminal reasons and checkpoint handling. No arbitrary stream resumption or hidden reasoning display. Provider deviations require live tests. |
| 18 | T / P | LiveAnswer freezes completed Markdown blocks and rerenders the active tail. Native test renders incomplete code fences. Selection inside the moving tail can reset. Math typesetting open. |
| 19 | P | Language-specific local lexical rules, labels, code export, copy, wrapping, numbering, collapse/expand, horizontal scrolling. Highlighter is bounded and approximate. Maintained full language grammars remain open. |
| 20 | P | Optional first-answer NVIDIA title call, manual title protection, no incognito title generation, local fallback. Extra quota disclosed. Actual model results untested. |
| 21 | T / P | Per-chat debounced drafts, disk reopen test and interrupted-task fixture. Checkpoint intervals can lose recent text on abrupt termination. No continuation guarantee. |
| 22 | T / P | HTTPS, redirects disabled, typed HTTP errors, timeouts, first-output and overall watchdogs. Opt-in retry only on rejected generation 429/503, capped exponential jitter, numeric Retry-After. No automatic retry after content. HTTP-date waits, proactive connectivity monitoring and provider-wide pacing open. |
| 23 | T / P | Multi-job foreground service tested with mock transport, active recreation, notification routing and independent stop identifiers. Device background limits, notification tap routing, power and OS timeout behavior unverified. |
| 24 | P | Project creation, descriptions, instructions, chats, scoped search, memory, files, JSON export and deletion. Retrieval isolation tested. Project restore and atomic multi-table project deletion remain open. |
| 25 | P | SAF picker, preview, validation, bounded UTF-8, DOCX text and Android 15 PDF text on devices with S extension 13+, chunking and retrieval. File excerpts go into model prompts. No OCR, scanned-page or vision claim. File providers and document fidelity need device validation. |
| 26 | P | Editable Android dictation, TTS languages, voice, speed, focus, chunk playback and stop. No real-time voice model or guaranteed seek/resume. Audio routing unverified. |
| 27 | T / P | Bounded schemas, native quiz, checklist, comparison, timeline, flow, bar chart, arithmetic fields, Markdown tables. Invalid schemas fall back to code. Widget tests cover parsing and arithmetic. No generated script execution. |
| 28 | P | SAF text, Markdown, JSON, line-oriented CSV and PDF generation, code export, backups, projects, native sharing. CSV safety and JSON round trip tested. PDF layout needs device review. DOCX/XLSX writing absent. |
| 29 | P | Light Saffron screens, active chats, projects, research and memory controls. See synthetic native renders. Full visual QA across form factors remains. |
| 30 | P | Explicit branches, transcript search, alternatives on successful regeneration, editing with replacement warning, priority, response metadata, timestamps and scroll anchors. Pixel-perfect restoration unverified. |
| 31 | P | Existing animation tokens and native transitions preserved, entry animations on chat switch, progress and expansion. Not all dialogs or attachment paths have custom motion. Frame timing unmeasured. |
| 32 | P | Settings expose implemented model, search, memory, concurrency, retry, voice, privacy, usage, export and license controls. No source whitelist, explicit accessibility settings page or background-specific quota slider. |
| 33 | P / B | Keystore alias and HTTPS policy preserved. Database and preference backup exclusions, protected key and incognito windows, clipboard sensitivity, file limits and redacted numeric diagnostics. No live cryptographic/device validation or independent penetration test. |
| 34 | T / P | Indexed Room stress fixture, RecyclerView and throttled rendering. Startup memory still scales with history. Device startup, frame, battery, peak memory, cancellation and bandwidth profiling open. |
| 35 | P | Existing IME and font tests, content descriptions, gesture drawer, system animation gate, error announcements and minSdk 26 retained. TalkBack, large-font landscape and real IME need manual verification. Deprecated APIs remain. |
| 36 | P | Reported usage, local context estimate, per-answer counts, saved daily and chat totals. Counts exclude failed/empty attempts and auxiliary title/planning calls. No pricing estimate. |
| 37 | N | No connector, sync, vision, code sandbox or external autonomous runtime was configured. No corresponding user-facing controls. A general extension SDK remains open. |
| 38 | P | Request UUID, model, elapsed, first-output latency, retries and search counts on saved responses. User export omits IDs, credentials and message text. Error-only jobs are not a durable diagnostic ledger. |
| 39 | T / P | Unit and Robolectric suites use deterministic provider fakes. See reports for cases. Native crypto, airplane mode, arbitrary device file providers and real API tests remain. |
| 40 | T / B | Local Room stress fixture and concurrent mock service. No physical-device stress, power, low-memory, emulator or upgrade run. |
| 41 | T / P | Local Gradle gate and generated schema. See exact results and remaining warnings. No instrumentation target. |
| 42 | P / B | Workflow retains permanent identity, expands gates, reports and alignment checks. CI, certificate and signed checksum verification pending authorization. |
| 43 | P | Staged local work integrated in one worktree. No intermediate release. |
| 44 | P | No unsigned distribution, hidden build errors, uploaded private test data or credentials. Explicit omissions are recorded here. |
| 45 | P / B | Local gates do not settle physical installation, live services, production crypto or all aspirational capabilities. This candidate is not cleared for production use. |
| 46 | P | Source, patch, schema, audit, dependency notes, QA evidence, native renders and recovery plan supplied. Signed deliverable intentionally pending. |
| 47 | B | No commit, push, workflow dispatch or publication. Explicit release approval is outstanding. |
