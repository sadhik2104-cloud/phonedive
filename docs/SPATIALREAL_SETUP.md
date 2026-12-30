# SpatialReal avatar setup for SADHIK JARVIS

The Android app uses SpatialReal **SDK mode**. Gemini Live remains the assistant brain; its 24 kHz mono PCM16 response audio is forwarded to SpatialReal for avatar lip-sync. When a SpatialReal session is unavailable, the existing local audio player remains the fallback.

Configured IDs:

- App ID: `app_my9pu9xt_1o11nni`
- Avatar ID: `94a60c13-e835-4bde-aa93-00a1cf178dcd`

## 1. Add the server-only secrets to GitHub

In the GitHub repository, open **Settings → Secrets and variables → Actions → New repository secret**. Add:

| Secret name | Value |
| --- | --- |
| `CLOUDFLARE_API_TOKEN` | Cloudflare API token with permission to deploy Workers Scripts |
| `CLOUDFLARE_ACCOUNT_ID` | Your Cloudflare account ID |
| `SPATIALREAL_API_KEY` | The API key created for the SpatialReal App ID above (not the App ID) |
| `SPATIALREAL_DEVICE_ACCESS_KEY` | A random, private device gate key of at least 32 characters. Generate it in a password manager. Enter the same value into JARVIS when the app prompts you.

Do not put the SpatialReal API key in the Android app, `local.properties`, or a committed file. Only the Worker receives it. The device gate key is also a GitHub/Worker secret; JARVIS stores the value you enter in Android Keystore-encrypted preferences and sends it only to your Worker as a Bearer token.

## 2. Deploy the token Worker

In **GitHub → Actions → Deploy SpatialReal token Worker → Run workflow**, run the workflow on this branch.

The Worker is named `sadhik-jarvis-spatialreal-token`. In Cloudflare, open **Workers & Pages**, select that Worker, and copy its `workers.dev` URL. The app endpoint is:

```
https://<your-worker-host>/session-token
```

The Worker requires the private device gate key and applies a best-effort per-IP rate limit of 10 token requests per 60 seconds before exchanging the server-side SpatialReal API key for a one-hour session token. The key is not bundled in the APK or repository. On the first launch with the Worker URL configured, JARVIS prompts for this device key once and stores it encrypted with Android Keystore.

## 3. Give Android builds the public Worker URL

In GitHub repository **Settings → Secrets and variables → Actions → Variables**, create this repository variable:

- Name: `SPATIALREAL_TOKEN_URL`
- Value: the full HTTPS endpoint from step 2, ending in `/session-token`

Then run **GitHub → Actions → Build & Release Android APK → Run workflow** on this branch. The Android build reads the variable into `BuildConfig`; it is a public endpoint, not a secret. The current signed build is version `1.9.6` (versionCode `29`).

For a local Android Studio build instead, add this line to the ignored `android/local.properties` file:

```properties
phonedive.spatialreal.token_url=https://<your-worker-host>/session-token
```

## 4. Runtime behavior

- The idle avatar is loaded when the JARVIS home screen is foregrounded.
- The billable SpatialReal session starts only while the in-app voice session is active.
- Leaving the app ends the SpatialReal session; returning can start it again.
- Gemini Live PCM is streamed in order; an end-of-turn marker is sent after the final audio chunk.
- If the token endpoint is not configured or the device cannot initialize the SDK renderer, the existing animated JARVIS face and local voice playback remain available.

SpatialReal's Android SDK requires a 64-bit ARM device with Vulkan 1.0 support. The app itself requires Android API 30 or later.

## 5. CLI sign-in

The CLI login is account-management tooling; the Android SDK integration uses the App ID, avatar ID and runtime session token. The repository integration is configured without a CLI login. Run `spatialreal login` on a machine with the SpatialReal CLI only when you need to manage the SpatialReal account from that machine.
