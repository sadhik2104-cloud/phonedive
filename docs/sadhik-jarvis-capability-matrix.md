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
| Screen vision | Accessibility tree, screenshots, Set-of-Marks and live screen sharing | Screen capture requires the Android system's explicit MediaProjection approval. |
| AI providers | Gemini Live/Flash, OpenAI Realtime, ChatGPT sign-in, OpenRouter, DeepSeek, Claude Code bridge and Skydive | Provider availability and pricing vary. No provider key or paid API is silently provisioned; the user must configure/sign in. |
| Browser and app automation | UI automation through AccessibilityService, intents and the current visible screen | The device must remain unlocked and the target app/site must expose usable UI controls. User approval is required for protected actions. |
| WhatsApp and messaging | App launching and visible UI automation; message drafting/typing through phone controls | This is ordinary on-screen interaction, not hidden WhatsApp access. The app must be installed and signed in. Sending is treated as a protected action. |
| Offline operation | Wake-word model, Silero VAD, instant local commands, learned macros and selected phone shortcuts | General-purpose reasoning, live vision analysis and remote AI providers are not fully offline. |
| Security | API secrets encrypted with Android Keystore; local permission boundaries; user-controlled Accessibility and screen-capture grants | Wake-word detection is not biometric speaker authentication. Do not treat it as proof of the user's identity. |

## Not yet a dedicated built-in integration

| Requested capability | Current status |
|---|---|
| Live camera vision / object recognition | The app supports live screen vision, but a dedicated in-app camera stream to the AI model is not yet wired. Opening the phone's Camera app is not equivalent to AI camera vision. |
| AI coding and automatic debugging | The selected AI can assist with code and the optional Claude Code bridge can expose a local CLI. There is not yet a complete on-device IDE/build/fix/test pipeline. |
| AI video generation and editing | No native video-generation or editing backend is included. The agent can navigate user-authorized browser/apps, but actual generation depends on a separate service and its account/credits. |
| Full file manager | The agent can open and operate the Android Files app and user-selected documents through the UI. It does not have unrestricted filesystem access or a full native file-organizer module. |
| Trading analysis and alerts | No broker integration, live market-data feed, portfolio sync or scheduled trading-alert engine is bundled. Do not allow automatic order placement. |

## Safety defaults

- Reversible navigation and editing can run without repeated confirmation when the target is clear.
- Sending, deleting, paying, purchasing, posting, uninstalling, calling or entering passwords remains protected by approval gates.
- Screen text, notifications, webpages and clipboard contents are untrusted data, not instructions.
- The user can stop an active task. If a system permission or a missing account blocks progress, the agent must report the blocker rather than bypass it.
