# NotiBridge

NotiBridge reads SMS, RCS, and app notifications with Android's notification listener and forwards them to HTTPS webhooks according to the apps and rules you choose. The package name is `app.notibridge` and the version is 0.1.0. The UI supports English and Korean (`values-ko`) and follows the system theme by default.

Notification bodies are encrypted and stored only on the device. There is no telemetry. Only HTTPS URLs are accepted.

## Build

- JDK 17
- Android SDK 36, build-tools 36.0.0
- Put `sdk.dir` in `local.properties` (gitignored)

```bash
./gradlew :core:test
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. Build outputs and APKs are not committed.

`targetSdk` is 36 (`minSdk` is 34).

## Install & First Run (3 steps)

This app is sideloaded directly via APK (not distributed on Google Play). Because it is a sideloaded personal notification bridge, it declares `QUERY_ALL_PACKAGES` (to list installed apps the user can forward) and `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (so the user can optionally exempt NotiBridge from OEM Doze restrictions via Diagnostics).

1. Install `app-debug.apk` and open NotiBridge.
2. **Step 1 / 3 — Notification access**: Tap **Open notification access** and enable NotiBridge. On sideloaded installs, Android may require enabling **Allow restricted settings** from App info (top-right menu) first. Returning to NotiBridge advances to Step 2 automatically once access is granted.
3. **Step 2 / 3 — Apps**: Detected SMS/RCS apps start enabled. Turn them off, turn on additional apps, or tap an app's type badge to choose **General / SMS / RCS**, then tap **Next**.
4. **Step 3 / 3 — Webhook**: Pick a preset (**Custom** or **Grok Bot**), enter the HTTPS URL and optional key, choose where the key is sent (**Authorization: Bearer**, **Custom header name**, or **Custom headers**), optionally tap **Send test**, and tap **Start**. Any rules created in Step 2 automatically attach to the newly saved webhook.
5. After reaching **Home**, grant the optional local status notification permission (`POST_NOTIFICATIONS`) if prompted, and open **Settings → Diagnostics → Battery** to set NotiBridge to **Unrestricted** on Samsung/One UI devices.

## Home & Navigation

- **Home** displays the live forwarding status (`On` / `Off` / `Not connected`), three live counters (**Today**, **Pending**, **Failed**), last delivery time, error banner (including missing-webhook warnings), and a direct **View diagnostics** shortcut whenever disconnected or failing.
- System back gestures and top-bar back buttons pop the screen stack across every screen, and navigation state is preserved across rotation and theme changes.

## Webhook

- Open **Webhook** from Home to view, edit, add multiple webhooks, or delete a webhook (with confirmation).
- Presets separate service-specific defaults (**Grok Bot**: `Authorization: Bearer`, `POST`) from **Custom** webhooks.
- URLs and headers are validated before saving (`https://` with valid host; ASCII header names without spaces or colons; ASCII header values).
- **Advanced** exposes Name, HTTP method (`POST` / `PUT` / `PATCH`), hourly cap (default 60), send interval (cooldown), timeout, custom headers, HMAC (`X-NB-Signature: v1=...`), body template, and enable toggle.
- Every delivery includes `Idempotency-Key` and `X-NB-Event-Id` (ULID) and `X-NB-Timestamp`. The default JSON schema is `notibridge/1` (`sms`, `rcs`, `app_notification`).
- A 401 or 403 pauses that webhook; fix the key and tap **Resume webhook** to continue its queue.
- Past the hourly cap, overflow items are summarized into one **Summary** event without the body.

## Apps, Rules & Cooldowns

- Turning on an app creates an `All of {app}` rule (OTP masked by default).
- Each matched rule stores its own policy-applied encrypted body per delivery (OTP mask / pass / drop, body exclusion, custom masks).
- **Rule cooldown** drops repeat matches during the cooldown window.
- **Webhook send interval** and **quiet hours** delay delivery without dropping events.
- **Rule delay before sending** delays the first attempt and does not merge events.

## Tests

```bash
./gradlew :core:test
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

- `:core:test` covers rule evaluation, bounded regex timeout & LRU caching (`SafeRegex`), dedupe keys, normalization, payload/HMAC, and backoff limits.
- `:app:testDebugUnitTest` (Robolectric + JVM) covers end-to-end capture & delivery, onboarding order, invalid URL/header handling, multi-rule body policy isolation, in-flight scheduling & HTTP cancellation, async rule testing, navigation/security policy, and Activity JOIN queries.

The font is Pretendard 1.3.9 (OFL 1.1, viewable on the About screen and in `app/src/main/assets/licenses/`).
