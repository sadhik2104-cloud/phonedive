# SADHIK JARVIS — Autonomous Android Operator Architecture

This document describes the implemented Android execution path and the staged local-model roadmap. It distinguishes working integrations from candidate models so that model names are not mistaken for installed runtimes.

## 1. Live speech-to-text, like a chat composer

The voice input path uses both supported sources:

- Android `SpeechRecognizer` with `RecognizerIntent.EXTRA_PARTIAL_RESULTS` and `RecognitionListener.onPartialResults()`.
- `GeminiTranscriber.Callbacks.sttPartial()` when the configured streaming transcription provider is available.

Every partial hypothesis now updates the JARVIS user transcript bubble while speech is in progress. On Gemini Live turns, if output transcription arrives but the server supplies no PCM audio payload, JARVIS speaks the response through local Android TTS as a fallback. Android TTS selects a supported locale when the requested Tamil/Arabic voice data is missing, rather than silently dropping the utterance. The final hypothesis uses the same display path and then continues through `Agent.onSpeech(..., final = true)` into the existing task router. The preview is transient UI only; it is not added to long-term memory. If Android or the transcription provider revises a phrase, the preview is replaced with the newer hypothesis.

## 2. Cross-app live dictation

The explicit **Live Dictation — type into any app** setting routes speech recognition away from the agent command planner and into the currently focused editor:

1. The user enables Live Dictation, opens an app such as WhatsApp, and taps its message composer.
2. Android `SpeechRecognizer.onPartialResults()` or the Gemini transcriber supplies a growing text hypothesis.
3. On Android 13+, the restricted `AccessibilityInputConnection` API verifies the previous partial is still immediately before the caret with `getSurroundingText()`, removes only that exact previous hypothesis with `deleteSurroundingText()`, then inserts the newer full hypothesis with `commitText()`.
4. The final hypothesis follows the same verified replace-and-commit path. No Send/Enter action is triggered.
5. The mode refuses password/sensitive inputs. Say **“stop dictation”** to switch back to normal JARVIS voice commands.

Android 11/12 uses an AccessibilityNodeInfo `ACTION_SET_TEXT` fallback when the focused editor exposes a writable node. App-specific custom/secure fields may not support that fallback.

## 2. Screen context: Android Accessibility Services API

Normal Start/Activate does not call `MediaProjectionManager.createScreenCaptureIntent()`. It uses the Accessibility UI tree for semantic screen context and does not trigger Android's screen-recording/casting confirmation. Skydive's visual live mode remains gated by explicit screen-sharing consent; without that consent, activation stays voice-only rather than opening the system capture dialog.

The operator already declares an `AccessibilityService` with `canRetrieveWindowContent`, interactive-window retrieval and view-ID reporting. Its screen pipeline is:

1. `AgentService.onAccessibilityEvent()` listens for window, content, focus, click and text-change events.
2. `Screen` obtains the active window through `rootInActiveWindow` / `windows`, traverses `AccessibilityNodeInfo`, and creates an `Observation`.
3. An `Observation` includes the foreground package, semantic labels, editable fields, bounds, UI roles, focus and a content fingerprint.
4. Window/content events invalidate the cache; a short background refresh prepares the next observation.
5. Before acting on a previously observed target, the `Executor` checks that the same target is still present in the same window.

Accessibility trees are not a universal screenshot: some apps expose little or no semantic content, and secure/password surfaces must not be treated as readable text. JARVIS falls back to an explicitly permitted screenshot/vision path when the tree is sparse. Screen capture and cloud sharing remain permission- and provider-dependent.

## 3. Local and multimodal model strategy

### Integrated today

- **Qwen3-0.6B INT4 via LiteRT-LM** is the optional downloaded local text model (`LocalBrain`). The current implementation is text-only and is used for short read-only offline answers after physical-RAM and free-memory checks.
- **YOLO11n via ONNX Runtime Android** is the separate on-device camera object detector. Android NNAPI is attempted first, with CPU fallback. It is not a general image-reasoning LLM.

### Named model candidates, not currently installed

- **Llama-3-8B-Instruct**: a candidate text-reasoning profile for a future higher-memory Android device or a local LAN/desktop inference server. It is not currently downloaded or wired into the LiteRT-LM runtime.
- **Llama-3.2-Vision-Instruct**: a candidate visual-reasoning model. Meta publishes Llama 3.2 Vision in **11B and 90B** sizes; those are not realistic default local models for this Dimensity 6300 phone. A production Android implementation would require a compatible multimodal runtime, quantised weights, memory checks and measured thermal/latency testing before enabling it.
- **Gemma 3n (E2B/E4B)** is another multimodal candidate to evaluate with LiteRT-LM's image/audio content path. It must still be benchmarked on the target device before being offered as a local vision model.

Do not display a model as “ready” until the complete model package is installed, its checksum is validated, the runtime can load it, and a smoke inference succeeds. Keep the APK small by downloading model weights separately.

## 4. Proactive Execution Loop and dynamic tool invocation

The existing `Agent` and `Executor` form the operator loop. The control cycle is:

1. **Observe** — collect the latest `Observation` and optional permitted screenshot/camera frame.
2. **Understand** — classify the request; use deterministic local routing for known shortcuts and the model planner for multi-step tasks.
3. **Plan** — produce a bounded sequence of structured `Cmd` actions rather than arbitrary executable code.
4. **Authorise** — apply the tool allowlist, current app/session state, user-touch cancellation and sensitive-action confirmation rules.
5. **Invoke** — route each command to `Executor.runFast()` when no screen tree is needed, otherwise to `Executor.run()` against the current observation.
6. **Wait for UI settle** — use accessibility event timestamps and `awaitIdle()` instead of assuming a fixed screen transition.
7. **Verify** — obtain a fresh observation and compare its fingerprint/semantic diff with the expected result.
8. **Recover** — retry only a bounded, idempotent action when the target is still valid; otherwise pause and ask the user. Never report success from an attempted tap alone.
9. **Learn** — store only appropriate task summaries/macros in the existing encrypted local memory; do not store credentials or password fields.

The tool surface is dynamic at the planner level but restricted at execution: a model can request only supported `Cmd` verbs, and the native executor maps those verbs to Android intents, accessibility actions or built-in tools. A model response is data, not permission to execute arbitrary shell/code.

## 5. Safety and lifecycle gates

- Accessibility access is enabled by the device owner in Android Settings.
- Microphone and screen capture run only under the user's selected session/mode and Android permissions.
- Payments, purchases, sending messages, deleting data, credential entry, external sharing and account/security changes require explicit user confirmation or a safe draft-only step.
- Password and sensitive nodes are excluded from text capture and memory.
- Lock-screen / screen-off states pause screen-dependent execution. User interaction can cancel or invalidate a pending action.
- Every autonomous action has a timeout, bounded retry policy and a verifiable postcondition.

## 6. Staged Android upgrade path

1. **Input layer** — show live partial speech in the UI; commit final text once and prevent duplicate command dispatch.
2. **Context layer** — keep the Accessibility event-driven UI tree fresh; redact sensitive nodes; use screenshots only when permitted and necessary.
3. **Model layer** — keep Qwen3-0.6B INT4 as the low-resource local text fallback; evaluate Gemma 3n multimodal locally; treat Llama-3-8B-Instruct and Llama-3.2-Vision as high-memory/server candidates until device benchmarks pass.
4. **Planner layer** — convert the request into typed tool calls with arguments, preconditions and expected postconditions.
5. **Execution layer** — call the existing native `Executor`; observe after each state-changing step; verify outcomes and perform bounded recovery.
6. **Memory layer** — retrieve relevant user-approved preferences and prior task summaries; keep storage encrypted and exclude secrets.
7. **Proactive layer** — schedule only user-authorised, battery-bounded checks while a foreground session is active; notify before performing consequential actions.
8. **Validation layer** — run unit tests, build the APK, then test on the actual phone for transcription lag, UI-tree coverage, model load, inference latency, battery and thermal behaviour.

## 7. Current implementation boundary

This change enables live transcript rendering. The Accessibility screen-context pipeline, typed action executor, confirmation gates, local Qwen3 text model and YOLO11n camera detector already exist. It does **not** claim that Llama-3-8B-Instruct or Llama-3.2-Vision has been installed or is running on the phone. Those require a separate compatible runtime/model package and on-device benchmarks.
