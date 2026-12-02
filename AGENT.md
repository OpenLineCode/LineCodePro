# AGENT.md

Guidance for working in this repository.

## Project

LineCode Pro (`cn.lineai`) is an Android AI coding workspace: a streaming chat with a tool-call
loop over a user-selected project tree, plus SSH/Termux, MCP, Skills, image tools and phone control.
Pure Java 11, hand-written Views (no Kotlin/Compose/XML layouts), hand-written DI, AGP 9.2.0,
`compileSdk = 36`, `minSdk = 26`, `targetSdk = 36`.

The legacy Java tree was removed in the rewrite; only `:ipc` and `:terminal-provider` remain from
the original repository. All code now lives under `modules/` (plus the thin `:app` shell).

## Module layout

- `:core-model` — pure domain models (`Message`, `ModelConfig`, `ThemePalette`, `Project`, `Skill`, ...)
- `:core-kernel` — `Graph` DI, `Scheduler`, `Clock`, `Observable`, `Scope`, errors, `Ids`
- `:core-mvi` — `Store/Presenter`, `ScreenId/ScreenKey/BackStack/ScreenRegistry`
- `:core-service` — cross-feature interfaces (`SettingsAction`, `LinkPolicy`)
- `:engine-protocol` — wire DTOs, SSE parser, OpenAI/Anthropic/Codex codecs, `ToolCallMerger`
- `:engine-prompt` — `assets/prompts/**` single source of prompt templates + strict renderer
- `:engine-ai` — `HttpModelClient`, probes, MCP/SkillHub/vision/image clients
- `:engine-local` — llama.cpp JNI backend (`NativeLlamaEngine`, arm64)
- `:engine-agent` — `ToolLoopEngine` state machine (`ToolLoopState/Decider/NextAction`)
- `:tool-api` — `Tool`, `ToolContext`, `ToolResult`, `ToolSchemaBuilder`, `PathPolicy`, `DiffSink`
- `:tool-builtin` — workspace file tools, shell, web search, TODO
- `:tool-mcp` / `:tool-agent` / `:tool-media` / `:tool-phone` — tool families
- `:data` — Store interfaces + SQLite implementations, migrations, archive
- `:ui-tokens` / `:ui-i18n` / `:ui-kit` / `:ui-markdown` — tokens, strings, Views, Markdown
- `:feature-chat/settings/models/extensions/workspace` — screens and controllers
- `:platform-shell` — shell subsystem: background-shell registry + backends, terminal provider
  gateway, SSH service/workspace, Termux client, provider discovery facade. The only rewritten
  module allowed to depend on the frozen `:ipc`
- `:platform-android` — scheduler, accessibility service, keep-alive service
- `:runtime` — composition root (`AppGraph`), screen factories, SAF/archive dispatch
- `:app` — `NextApp` + `MainActivity` shell only (≤1,800 Java lines total including the mandatory per-method Javadoc, no page construction)
- `:arch-test` — mechanical architecture guards

## Data

`modules/data/.../LineCodeDatabase` owns schema **VERSION = 16**: conversations, messages,
message_blocks, message_tool_calls, settings, models, model_providers, error_logs, memories,
extension_agents, extension_mcps, ipc_providers, projects, file_diffs. Model rows reference a
`model_providers` row that owns the protocol, base URL, credential and shared request headers;
`ProviderModelStore` resolves that provider into `ModelConfig` on every read and
`ProviderBackfill` adopts legacy model rows after a database or archive restore. Messages carry
`input_tokens/output_tokens/cached_tokens` plus `ttft_ms/duration_ms`; `SqliteUsageStatsStore`
aggregates them for the statistics page. Conversations carry `kind` (`''` user,
`agent`, `agent_transient`) and `parent_id`; `ConversationStore.list()` returns user
conversations only. Stores are synchronous; callers use `Scheduler.io`. `SettingsStore` is write-through with `invalidate()` after archive restore.

## Chat and tools

`ChatController` drives `ToolLoopEngine` (stream → tool batch → stream ...). Assistant tool calls
are persisted in `message_tool_calls`, TOOL results as messages (optionally with image blocks).
`ChatState` exposes pending approvals; `ChatScreenView` renders the approval panel. The composer attaches images and arbitrary files; FILE blocks persist their text and `Message.wireText()` injects them into model requests while user rows show file chips. Session
behaviour is three independent switches (chat, plan, phone control) plus one exclusive permission
mode (`auto`/`confirm`/`readonly`); read-only permission rules out phone control. The tool catalog
is constant in every mode: switches and permissions are enforced per call by `ToolModes.denyReason`
through the engine's `ToolGate`, never by dropping declarations, so the request prefix stays
cacheable. The chat system prompt is one frozen asset with no placeholders; everything that varies
(switches, permission, plan, memory, workspace guidance) travels as a durable `<context>` user
message that `ChatContext` re-emits only when its text changes. MCP tools come from `tools/list` and
always require approval; approval decisions live in feature-chat's `ApprovalPolicy`. Context
compaction replaces the oldest range with one summary at 80% of the model context (50% with soft
compaction), moves a persisted boundary once per compaction, and keeps a quarter-window tail; the
tail never opens on a TOOL row, and an unchanged history is never summarized twice. A turn ending
with unfinished TODO items re-wakes the agent (at most twice per user message) through a durable
check message. Provider prompt caching is explicit: Anthropic requests carry ephemeral
`cache_control` breakpoints on the system prompt, the last tool and the last message block, and
OpenAI-compatible/Codex requests carry the conversation id as `prompt_cache_key`.
Reasoning levels are per model (`ModelConfig.reasoningLevels`, selected through the
`model.<configId>.reasoning` setting); the engine records per-request token usage, TTFT and stream
duration on the assistant row, `TurnAssembler` aggregates them into the per-turn stats line, and
the old context-usage sheet is the session statistics sheet.
Minimal mode swaps in a frozen one-sentence role prompt; learning mode injects memories, recent
conversation titles, enabled skills and skill paths through feature-chat's
`LearningContextProvider`, and those sections are part of the context message, never the system
prompt. Thinking scroll/auto-expand and process auto-expand
preferences are applied by `MessageRow`/`ProcessPanel`/`toolcall/ToolCallCardView` without
recreating views (auto-expand resolves the initial open state of incoming blocks only); per-step
thinking (`ai.stepThinking`) instead changes the assembled process items, so `TimelineView`
re-assembles the rows when it flips: reasoning between tool rounds becomes a disclosure of its own
before the calls it led to, call-only rounds still fold into one group, and a one-call group drops
its header count (`ToolCallGroupView.setPerStepMode`) because a per-step run would otherwise repeat
"used one tool". The reasoning body scrolls inside the shared `toolcall/BoundedScrollView`, whose
cap treats an unbounded parent spec as available height: the timeline measures its rows that way,
and reading the zero size as a bound collapsed an expanded body to nothing.

Timeline events: `ToolLoopEngine` emits one immutable `TimelineEvent` per occurrence
(TurnStarted, TextDelta, ReasoningDelta, AssistantCompleted, ToolCompleted, NoticeInjected,
ConfirmationRequired, TurnFinished, TurnFailed, BudgetExceeded, Retry); `ChatLoopBridge` posts
them onto `SerialEvents` and `ChatTurnPipeline` is the only writer of `Message.seq` (stamped when
rows are delivered on the event queue). The engine's in-memory history is ordered by list
position and never assigns persisted seq.

Runtime inbox: every asynchronous input reaches a loop as a `RuntimeEvent` (`ShellNotice`,
`AgentTurnCompleted` — final output only, 32 K truncated, `AgentMessage`, `AgentNeedsInput`,
`AgentFailed`, `WorkspaceChanged`, `UserMessage`) through the owner-scoped `RuntimeInbox`
(`ToolContext.inbox()`), drained at the three injection points: turn start, after a tool batch,
and after a final answer (keep-alive). `AgentEventBus` (runtime) owns the per-owner queues; the
root view folds background-shell completions into the same stream. An idle root is woken by a
non-empty inbox after each finished turn (`ChatInboxWake`), which starts a hidden-notice turn.

Sub agents: `SubAgentRegistry` (runtime) implements the `AgentRuntime` tool contract. Every
sub agent owns a conversation row (kind `agent` or `agent_transient`), an `agent_sessions`
record (schema v15: parent conversation, transcript conversation, agent definition slug,
workspace binding, status, last turn id) and a full `ChatController`, so transcripts and
session identity persist, compaction works and sessions run in parallel (one single-threaded
loop per agent; no shared locks). Every dispatch requires a `workspace` argument: the tool
resolves it relative to the caller's root through the same `PathPolicy` containment as the file
tools and binds the session's `ToolContext.workspaceRoot()` to that existing directory, so `.`
inside the sub agent is the bound directory rather than the parent's root; the binding is
persisted in the session record and reused on revive. SSH and terminal-provider workspaces are
unsupported: the dispatch accepts only `.` there and the sub agent keeps inheriting the parent
workspace. Creating a session and restoring one are separate paths:
`start()` creates the conversation and record, `restore()` reattaches to the record's
conversation (`openThen` restores history and seq), rebuilds the inbox and rebinds the stored
workspace path. Records still marked RUNNING/WAITING_INPUT at load time become INTERRUPTED
(the process died mid-turn) and revive on the next message; pre-v15 agent conversations are
migrated into records on first load. Agent tools (`agent_<slug>`) always return a
handle immediately and deliver their final output through the inbox. `persistent=true` creates
a messageable, revivable session with mutating tools allowed; its approvals surface in the root
approval panel (`ChatState.pendingApprovals` merge, routed back by agentId). The default
transient run is one-shot, read-only and auto-confirmed; the UI greys its composer.
`agent_list` / `agent_send` / `agent_wait` track and drive sessions; `agent_send` revives a
finished agent with a new turn (in its existing conversation, restoring the seq counter via
`openThen`) and delivers to a running agent through its runtime inbox — never through
`ChatController.send`, which is a silent no-op while a turn is running or being prepared
(`ChatController.busy()`). The agent drawer (workspace header chip) switches the chat
view between root and session conversations; model switching is root-only.

## Comment policy

- Every source comment is written in formal English. CJK is forbidden in comments as well as
  in literals; `verifyNoCjkLiterals` and the arch-test CJK check scan the whole source file,
  comments included.
- Comments describe intent and invariants, not narrate code. One line only when one line
  suffices; say why, not what.
- Every class and every non-obvious public method carries a Javadoc comment. `{@param}`,
  `{@return}` and `{@throws}` style is welcome; contractions, slang and first-person phrasing
  are not.
- Do not leave commented-out code behind. History belongs to git.
- Keep a comment attached to the change that made it necessary: update stale comments in the
  same commit as the code they describe.

## UI rules

- All user-visible text uses `R.string` (en/zh/ru); no CJK literals in code.
- Views are hand-written; no XML layouts, Kotlin, Compose or new runtime dependencies.
- Tool presentation comes from `ToolPresentation`/`ToolIcon`; UI must not branch on tool names.
- `ThemeBinder` restyles in place; never `removeAllViews()` for theme changes.
- Files ≤600 lines, constructors ≤8 parameters; blocked by `linecode.verify`.

## Build and verification

- Debug: `./gradlew :app:assembleDebug`
- Unit tests: `./gradlew test :app:testDebugUnitTest`
- Guards: `./gradlew verifyAll :arch-test:test`
- Release: `./gradlew clean :app:assembleRelease` (slim) and
  `./gradlew clean :app:assembleRelease -PlinecodeEnableLocalModel=true` (local model); both
  are signed from `signing.properties` and publish as `-slim.APK` / `-local.APK`.
- F-Droid packaging: `./gradlew clean :app:assembleRelease -PlinecodeFdroid=true` builds the
  unsigned slim APK without requiring `signing.properties` and without writing `app/release/`.
  Release builds pin `buildToolsVersion` 36.0.0 and keep resource shrinking off so the tagged
  source rebuilds reproducibly for F-Droid's signature-copy verification.
- Lint: `./gradlew :app:lintVitalRelease`

Architecture guards: `linecode.java`, `linecode.android`, `linecode.verify`, `linecode.app`
(build-logic) plus `:arch-test` (scans every module's main sources including `:app`, `:ipc`,
`:terminal-provider`). They enforce package ownership, dependency direction, file size, CJK-free
literals, no raw threads/locks outside sanctioned files, no UI string concatenation, stringly-typed
state (statuses only inside enums), en/zh/ru string key parity, prompt-catalog consistency
(manifest ↔ `PromptId` ↔ placeholders, no duplicate or orphan assets), the `:app` shell budget
(≤1,800 Java lines total), settings-key parity between `LegacyMigration` and `ToolModes`, and no
hand-written JSON object literals in main sources (`noHandWrittenJsonObjects`).

Sanctioned blocking-thread files (each documented here, list must stay minimal):
`platform-shell/LocalShellBackend` + `tool-builtin/ShellTool` (process
pipes cannot be drained with a timeout without a reader thread), `platform-android/AndroidScheduler`
+ `LineCodeAccessibilityService` (the scheduler/accessibility owners), and the legacy
`:ipc`/`:terminal-provider` provider processes (their own pump threads).

## Agent environment

- When a built-in file tool is available (`read` / `edit` / `write` / `glob` / `grep`), use it to
  change files. Do not patch source files through `bash`, `python`, `sed` or heredocs; the shell is
  for builds, tests and repository commands only.

## Versioning and changelog

- `releaseVersionName` in `app/build.gradle.kts` is the public version (e.g. `2.0.0`, no suffix);
  `versionCode` increases by one for every release. Bump both in the same commit as the changelog.
- The changelog is one file per version per language under `update/`: `update/en/<version>.md` and
  `update/zh/<version>.md`, where `<version>` matches `releaseVersionName` (e.g. `update/en/2.2.4.md`
  and `update/zh/2.2.4.md`; pre-release tags keep their suffix, e.g. `2.0.0-next.md`). Each file
  starts with the `# v<version>` title and uses `###` section headings. There is no single
  `update.md`; do not recreate it and do not append new versions to existing files — a release
  adds its own files.
- Every changelog update is bilingual: a release adds both the English file (`update/en/`) and the
  Chinese file (`update/zh/`) describing the same changes. Historical entries up to `v2.0.0-next`
  exist as Chinese-only files; never backfill or rewrite them.
- Changelog files and pull requests describe only differences from the last published release. Never
  document a defect that existed only in an unreleased development iteration (for example a
  regression introduced while developing the branch and fixed before release): remote users never
  encountered it. Describe shipped behaviour, not development history.

## Pull requests

- Pull request titles, descriptions and commit messages are written in English.
- Every pull request must keep the CLA acceptance line from
  `.github/pull_request_template.md` exactly unchanged, tick that box and add the exact
  `CLA Signature: @<github-login>` line for the pull request author; the required `CLA / verify`
  check validates both and blocks the merge until they match. Do not restyle, translate or reformat
  the CLA lines.
- Fill in the template sections with the shipped user-visible behaviour and the commands actually
  run; UI changes need before/after screenshots or recordings.

## Do not / 禁止事项

- Do not resurrect `MainCoordinator`, `ScreenFactories`, `cn.lineai.mvp`, or the legacy
  `cn.lineai.ui.component` / `cn.lineai.data.repository` / `cn.lineai.ui.theme` packages.
- Do not add feature→feature dependencies, Android imports in core/engine, split packages, or a
  module without adding it to `settings.gradle.kts`, `Modules.java` and a package root.
- Do not add new branches to `PageFactory`, `SettingsPageFactory` or `FeaturePageFactory` for every
  screen; screen ownership and page construction belong to the feature that owns the screen.
- Do not branch on tool names, tool families or domain names in UI code. Add metadata through
  `ToolPresentation` / `ToolIcon` and let `ToolRegistry.presentation(...)` resolve it.
- Do not hand-concatenate JSON, tool schemas or prompts. Use `ToolSchemaBuilder`, the prompt assets
  in `engine-prompt`, `PromptRenderer` and the manifest/PromptId guards. A Java string literal that
  starts with `{"` fails `noHandWrittenJsonObjects` (the tool-card preview samples are exempt).
- Do not create a second Skill/SkillHub/GitHub install path. Reuse `SkillStore.importSkill` and
  `RemoteSkillInstall`.
- Do not add `new Thread`, `Executors`, `Handler`, locks/latches, `Thread.sleep` or `while(true)` in
  feature/core/engine code. `platform-android` owns the scheduler; exceptions are only the files
  listed under "Sanctioned blocking-thread files" above. Sub agent sessions must stay
  lock-free: one `ToolLoopEngine` per session, no shared mutable state beyond the registry's
  concurrent maps and its single wait/notify monitor.
- Do not reintroduce a synchronous agent bridge (`NestedAgentRunner` is retired): every agent
  invocation starts an asynchronous session and reports through the runtime event inbox.
- Do not add static mutable fields, `rawJson`/`raw_json`, stringly-typed state, empty catches,
  `getMessage()` in user-visible text, CJK literals or UI text concatenation.
- Do not build views with XML layouts, Kotlin, Compose or a new UI framework. Views are written in
  Java 11; user-visible text lives in `R.string` for en/zh/ru with identical key sets.
- Do not call `removeAllViews()` from `applyTokens`/theme callbacks. Restyle existing views in place.
- Do not exceed 600 lines per file or 8 constructor parameters. Keep methods and field counts small;
  the 600-line limit is a hard failure, not a target.
- Do not add a prompt asset without a `manifest.json` entry, a `PromptId` entry and no orphan
  assets. Do not reintroduce prompt fallback literals in Java or `strings.xml`.
- Do not put local-model code in the default APK. The slim build must contain no
  `engine-local`, `LocalModelClient`, `LocalModelPage`, `LocalModelBridgeImpl` or llama/ggml `.so`.
  Gate local sources with `linecodeEnableLocalModel`; never add them to `src/main`.
- Do not build slim and local variants over the same incremental output without `clean`. Release
  artifacts are named `LineCode Pro <version>-slim.APK` and `-local.APK`; neither may overwrite
  the other.
- Do not extend the schema without a migration and tests, and never silently open a new database
  file while abandoning existing user history.
- Do not bypass `PathPolicy` except through the explicit user switch, and never log or archive
  credentials, API keys, signing material or private source.
- Do not commit `.workbuddy/`, `signing.properties`, build outputs, `local.properties`, generated
  archives or GGUF model files. They are intentionally ignored. The vendored llama.cpp headers and
  arm64 runtime in `third_party/llama-cpp` are a deliberate exception so CI can build the local
  model APK without a sibling checkout.
- Do not add CI on both pull requests and master merges. PRs are checked once; a master merge is
  handled by Release. Keep the CI trigger limited to pull requests.

## Notes

- Android ICU `Pattern` rejects an unescaped `}}`; prompt placeholders must be `\}\}`.
- `org.json` is `compileOnly` in JVM modules; Android provides it at runtime (never bundle the Maven jar).
- SkillHub integration covers store search/install, detail with SKILL.md and comments, WebView login
  and publishing through the official API.
- Local GGUF models require the arm64 native build (`linecodeEnableLocalModel=true` and the
  vendored `third_party/llama-cpp` headers/prebuilt runtime, including the LLVM OpenMP runtime
  that ggml links against).
