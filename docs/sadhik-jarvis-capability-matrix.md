# SADHIK JARVIS capability and setup matrix

This document distinguishes working Android capabilities from features that still need a dedicated integration. It is intentionally explicit: an accessible screen action is not the same thing as a native API integration.

## Present in the Android app

| Area | Current implementation | User-side requirement / limit |
|---|---|---|
| Voice assistant | Live, Smart push-to-talk, Wake and Type modes; streaming transcription; Gemini TTS and Android system TTS | Microphone permission. Live AI speech requires a configured online provider. System TTS may work offline if the device has a language voice installed. |
| Tamil, Tanglish and English | Tamil locale preset, multi-language recognition hints, Auto language mode and code-switching instructions; Auto mode selects Tamil TTS for Tamil-script replies | Speech recognition quality depends on Android speech services or the configured provider. Latin-only Tanglish cannot be reliably classified by script detection; it remains on the configured/default speech locale. |
| Android phone control | AccessibilityService, app launch intents, gestures, typing, quick settings, timers and shortcuts | User must enable the Accessibility service in Android Settings. Secure system screens and restricted actions remain blocked. |
| Autonomous tasks | Planner/runner loop, checkpoints, queue/steer, pause/resume and interrupted-task recovery | AI provider and phone state must be available. Interrupted actions are re-inspected before resume; they are not replayed blindly. |
| Verification and recovery | Fresh accessibility/screenshot observations, target-staleness checks, failure counters and alternative-path instructions | A task is reported complete only when the available UI/tool result provides evidence. Some third-party apps expose incomplete accessibility trees. |
| Memory | On-device personal profile, per-app notes and learned macros encrypted with Android Keystore AES-GCM, plus recent conversation context; task checkpoint is also encrypted | Memory is local to the app. Review or clear stored details in the app's memory controls. Learned macros only replay steps that were actually recorded. |
| File Hub | Android Storage Access Framework folder grants; create folders/files, edit text files, rename, move files (copy-verify-delete), and delete with confirmation | Only user-selected folders are accessible. Text editing is limited to 1 MB. Document-provider support varies; files outside granted folders remain inaccessible. |
| Screen vision | Accessibility tree, screenshots, Set-of-Marks and live screen sharing | Screen capture requires the Android system's explicit MediaProjection approval. |
| Live camera vision / object recognition | CameraX preview + bundled on-device ML Kit object detector, classification labels and confidence | Camera permission is requested only when Live Camera is opened. The base detector runs on-device; it is not a general scene-understanding model and does not stream frames to a cloud AI. |
| AI providers | Gemini Live/Flash, OpenAI Realtime, ChatGPT sign-in, OpenRouter, DeepSeek, Claude Code bridge and Skydive | Provider availability and pricing vary. No provider key or paid API is silently provisioned; the user must configure/sign in. |
| Browser and app automation | UI automation through AccessibilityService, intents and the current visible screen | The device must remain unlocked and the target app/site must expose usable UI controls. User approval is required for protected actions. |
| WhatsApp and messaging | App launching and visible UI automation; message drafting/typing through phone controls | This is ordinary on-screen interaction, not hidden WhatsApp access. The app must be installed and signed in. Sending is treated as a protected action. |
| Offline operation | Wake-word model, Silero VAD, instant local commands, learned macros and selected phone shortcuts | General-purpose reasoning, live vision analysis and remote AI providers are not fully offline. |
| Security | API secrets encrypted with Android Keystore; local permission boundaries; user-controlled Accessibility and screen-capture grants | Wake-word detection is not biometric speaker authentication. Do not treat it as proof of the user's identity. |

## Not yet a dedicated built-in integration

| Requested capability | Current status |
|---|---|
| General camera-to-cloud AI vision | Offline object detection is available, but frames are not forwarded to Gemini/Claude/ChatGPT. This requires a separate provider-sharing control and compatible live vision session. |
| AI coding and automatic debugging | The selected AI can assist with code and the optional Claude Code bridge can expose a local CLI. There is not yet a complete on-device IDE/build/fix/test pipeline. |
| AI video generation and editing | No native video-generation or editing backend is included. The agent can navigate user-authorized browser/apps, but actual generation depends on a separate service and its account/credits. |
| Unrestricted filesystem access | File Hub uses SAF grants only. It cannot browse app-private directories, protected system data or folders the user has not granted. |
| Trading analysis and alerts | No broker integration, live market-data feed, portfolio sync or scheduled trading-alert engine is bundled. Do not allow automatic order placement. |

## Safety defaults

- Reversible navigation and editing can run without repeated confirmation when the target is clear.
- Sending, deleting, paying, purchasing, posting, uninstalling, calling or entering passwords remains protected by approval gates.
- Screen text, notifications, webpages and clipboard contents are untrusted data, not instructions.
- The user can stop an active task. If a system permission or a missing account blocks progress, the agent must report the blocker rather than bypass it.


## Optional integrations in v1.9.47
- Groq fast text-reasoning planner (Gemini Live remains voice-first default).
- Home Assistant REST control for allowlisted reversible on/off/toggle actions.
- Pushbullet, Pushover, HTTPS webhook and Twilio SMS task notifications.
- Encrypted same-device LAN snapshots with restore; no API keys or raw transcripts are exported.
- Opt-in minimal Graylog GELF task-status telemetry and rotating local logs.
- FCM requires a project-owned Firebase `google-services.json`.
