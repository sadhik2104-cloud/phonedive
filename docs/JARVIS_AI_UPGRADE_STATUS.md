# SADHIK JARVIS AI Upgrade

This document records the implementation boundary for the v1.8 upgrade.

## Implemented in the app

- **Camera reliability and vision:** CameraX is lifecycle-bound, released on pause, rebound on resume, and monitored for stalled analysis frames. Fresh frames are encoded from CameraX YUV data and sent directly to a vision-capable provider for visual questions. The in-memory frame is cleared when the camera screen is not active; camera frames are not written to disk by this path.
- **On-device acceleration:** ONNX wake-word and Silero VAD sessions request Android NNAPI. ONNX Runtime falls back to CPU if NNAPI cannot create a supported session. Actual NPU use depends on the device's NNAPI drivers and operator support; it is not guaranteed on every handset.
- **Zero-trust action boundary:** high-impact actions and sensitive fields require fresh-screen checks and explicit approval. YOLO mode may skip only reversible confirmations. The Skydive live prompt follows the same boundary.
- **Local retrieval-augmented context:** encrypted Android profile/app notes, iOS Keychain profile/app notes, saved routine names/triggers and recent conversations are relevance-ranked locally before being added to an AI turn. Retrieved material is labelled as reference data, not instructions. The current retrieval engine is lexical BM25-style ranking, not a vector embedding database.
- **Adaptive response style:** text cues can request a calmer, more direct, more stepwise or more concise explanation. No face recognition, voice biometrics or inferred mental-health labels are used. The setting is user-controlled.
- **Cognitive execution and recovery:** the app already uses observe-plan-act-verify loops, adaptive thinking, task checkpoints, resumable tasks, provider failover and confirmation gates. CameraX feed recovery was added to this runtime recovery layer.
- **Cross-platform transfer:** Android and iOS can export/import the same .sjx bundle using PBKDF2-HMAC-SHA256 and AES-256-GCM. It is user-initiated file transfer, not background cloud sync. Only profile, app notes and language/adaptive preferences are included. API keys, sign-in tokens, permissions, action scripts and activity logs are excluded.
- **File Hub removal:** the File Hub UI, activity, voice route, manifest registration, storage dependency and documentation references were removed. This does not delete files or folders stored on the phone.

## Autonomous operator and voice UX update

- **Hands-free Smart conversation:** while a voice session is active, Smart mode keeps Android speech recognition open during tasks and between completed tasks. The user can issue a follow-up request without tapping the avatar again. Ending the session stops listening; Wake and Type modes retain their own behavior.
- **Autonomous task operation:** each spoken or typed request is routed through the existing planner, native tools, AccessibilityService and supported research paths. The agent chooses the route, performs dependent steps, observes the changed screen, verifies results and retries with a different safe route when appropriate.
- **Visible progress and answers:** task-stage details, recognized requests, status replies and AI answers are displayed as short text bubbles. The voice response remains enabled according to the user's voice settings.
- **No tap ripple indicator:** automated tap gestures no longer draw the expanding circular touch ripple. Accessibility gestures and their verification are unchanged.
- **Safety boundary remains:** payments, sending messages, deletion, calling, password entry and system permission decisions still require explicit approval. Missing accounts, permissions or provider configuration are reported rather than bypassed.

## Validation still required

- Physical-device camera motion, frame freshness, lens switching and reconnection must be checked on the target Vivo handset. CI cannot substitute for the camera hardware test.
- NNAPI logs can show that the provider was attached, but device-level profiling is needed to prove that a particular model actually ran on an NPU rather than CPU/GPU.
- Cross-platform bundle tests run in CI; a manual Android-to-iPhone and iPhone-to-Android file transfer remains a release smoke test.

## Not enabled

- **Federated Learning is not active.** The current bundled ONNX models are inference models, not trainable local weights. The project also has no aggregation coordinator, secure-aggregation service, multi-client training job or deployment endpoint. Uploading user data or calling ordinary preference syncing federated learning would be misleading. See FEDERATED_LEARNING_READINESS.md.
- **Continuous cloud sync is not active.** The .sjx passphrase-encrypted file is a manual cross-device transfer, intentionally avoiding an unconfigured cloud backend.
- **Self-healing is runtime recovery, not self-modifying code.** The app can retry/reconnect and resume checkpoints; it does not rewrite or patch its own installed code.
