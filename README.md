<p align="center">
  <img src="docs/images/icon.png" width="112" alt="NotiBridge app icon">
</p>

<h1 align="center">NotiBridge</h1>

<p align="center">
  <b>Forward Android notifications — SMS, RCS, and any app you choose — to your own HTTPS webhooks.</b>
</p>

<p align="center">
  <img src="docs/images/screenshots/home-light.png" width="240" alt="Home, light theme">
  &nbsp;
  <img src="docs/images/screenshots/home-dark.png" width="240" alt="Home, dark theme">
  &nbsp;
  <img src="docs/images/screenshots/home-error.png" width="240" alt="Home showing an authentication error">
</p>

NotiBridge listens to notifications through Android's notification listener, filters them with your rules, and delivers them to one or more webhooks with retries, signing, and an encrypted local queue.

| | |
|---|---|
| **Package** | `app.notibridge` |
| **Version** | 0.1.0 |
| **Platform** | Android 14+ (`minSdk 34`, `targetSdk 36`) |
| **Languages** | English, Korean |
| **Distribution** | Sideloaded APK (not on Google Play) |

---

## Contents

- [Highlights](#highlights)
- [Screenshots](#screenshots)
- [Privacy & Security](#privacy--security)
- [Getting Started](#getting-started)
- [Using the App](#using-the-app)
- [Webhooks](#webhooks)
- [Payload Format](#payload-format)
- [Rules](#rules)
- [Architecture](#architecture)
- [Building & Testing](#building--testing)
- [Permissions](#permissions)
- [License](#license)

---

## Highlights

- 📨 **Any notification source**: SMS, RCS, and any installed app you turn on.
- 🙂 **Easy settings per app**: send everything or only some, and list the words to skip. No technical terms.
- 🎯 **Expert rules**: conditions with AND/OR groups, OTP handling (mask, pass, or drop), custom masks, cooldowns, and per-rule routing.
- 🔁 **Reliable delivery**: persistent queue, exponential backoff, idempotency keys, hourly caps, and quiet hours.
- 🔐 **Signed requests**: optional HMAC-SHA256 signature on every delivery.
- 🩺 **Diagnostics**: checks for notification access, listener connection, battery optimization, network, and the queue in one place.
- 🌗 **Modern UI**: Jetpack Compose, light and dark themes, bottom navigation.

## Screenshots

### Onboarding

| 1 · Notification access | 2 · Apps | 3 · Webhook |
|:---:|:---:|:---:|
| <img src="docs/images/screenshots/onboarding-access.png" width="230" alt="Onboarding step 1: notification access"> | <img src="docs/images/screenshots/onboarding-apps.png" width="230" alt="Onboarding step 2: choose apps"> | <img src="docs/images/screenshots/onboarding-webhook.png" width="230" alt="Onboarding step 3: webhook with a successful test"> |

### Settings and diagnostics

| Settings | Diagnostics |
|:---:|:---:|
| <img src="docs/images/screenshots/settings.png" width="230" alt="Settings grouped by section"> | <img src="docs/images/screenshots/diagnostics.png" width="230" alt="Diagnostics checklist"> |

> [!NOTE]
> Screenshots are rendered from the real Compose screens with sample data.

## Privacy & Security

| Area | What NotiBridge does |
|---|---|
| **Storage** | Notification bodies are encrypted with an Android Keystore AES-GCM key and kept only on the device. They are deleted after the retention period (1, 7, or 30 days). |
| **Network** | Only `https://` webhook URLs are accepted. There is no telemetry and no third-party server. |
| **Secrets** | Webhook keys, secret headers, and HMAC secrets are stored encrypted. They are never exported, and are sealed with the Keystore key even while the screen rotates. |
| **Screens** | Screens that show notification content or credentials use `FLAG_SECURE`, which blocks screenshots and the recents preview. |
| **Regex** | User regexes run on [RE2J](https://github.com/google/re2j) (linear time). Lookaround, backreferences, and nested quantifiers are rejected, so a rule cannot hang the app. |
| **Fail-closed masking** | If a mask rule cannot run, the whole body is replaced with `[MASKED]` instead of being sent in plain text. |

## Getting Started

### 1. Install

Download or build `app-debug.apk` and install it on your device.

> [!NOTE]
> On sideloaded installs, Android may block notification access until you enable **Allow restricted settings** in *App info → ⋮ (top-right menu)*.

### 2. Complete onboarding (3 steps)

| Step | Screen | What to do |
|:---:|---|---|
| 1 | **Notification access** | Tap **Open notification access** and enable NotiBridge. When you come back, the app moves to the next step automatically. |
| 2 | **Apps** | Detected SMS/RCS apps start enabled. Turn on any other apps, or tap an app's badge to set its type (**General / SMS / RCS**). |
| 3 | **Webhook** | Pick a preset (**Custom** or **Grok Bot**), enter the HTTPS URL and an optional key, choose how the key is sent, tap **Send test**, then **Start**. |

### 3. Recommended after setup

- Allow the local status notification (`POST_NOTIFICATIONS`) when prompted.
- On Samsung / One UI, open **Settings → Diagnostics → Battery** and set NotiBridge to **Unrestricted** so Doze does not delay deliveries.

## Using the App

The bottom bar has four tabs:

| Tab | Purpose |
|---|---|
| **Home** | Forwarding status (`On` / `Off` / `Not connected`), a master switch, counters for **Today / Pending / Failed**, the last delivery time, error banners, and shortcuts to Webhook, Apps, and Notification settings. |
| **Activity** | A timeline of sent, pending, failed, filtered, and duplicate events. Each entry shows the app, title, and message as they were sent. Open one to read the full text, see where it went, or retry; delivery attempts (time, HTTP code, latency, response snippet) are under technical details. |
| **Apps** | Search installed apps, turn forwarding on or off, and set each app's type. Tap an app that is on to open its notification settings. |
| **Settings** | Theme, body retention, retry count, body exclusion, quiet hours, import/export, diagnostics, and license info. |

System back gestures and the top-bar back button work on every screen. Navigation state and form input survive rotation and theme changes.

## Webhooks

You can add several webhooks and route each rule to a different one.

**Authentication**

| Mode | Header sent |
|---|---|
| Bearer | `Authorization: Bearer <key>` |
| Custom header name | `<your header>: <key>` |
| Custom headers | Any header names and values you define |

**Advanced options**: name, HTTP method (`POST` / `PUT` / `PATCH`), hourly cap (default 60), send interval, timeout, custom headers, HMAC signing, body template, and an enable toggle.

**Headers on every delivery**

```http
Idempotency-Key: <ULID>
X-NB-Event-Id: <ULID>
X-NB-Timestamp: <unix seconds>
X-NB-Signature: v1=<hex HMAC-SHA256 of "timestamp.body">   # when HMAC is enabled
```

**Failure handling**

- Network errors, timeouts, `408`, `429`, and `5xx` are retried with exponential backoff, up to the configured attempt count and within 24 hours.
- Redirects (`3xx`) and permanent client errors are not retried.
- `401` / `403` **pauses** the webhook. Fix the key and tap **Resume webhook** to send the queued items.
- Over the hourly cap, extra events are combined into a single **Summary** event without the body.
- Deleting a webhook drops its queued items and detaches its rules. Detached rules then send to the default active webhook.

## Payload Format

The default body uses schema `notibridge/1`. You can replace it with a custom template that uses `{{field}}` tokens.

```json
{
  "schema": "notibridge/1",
  "event_id": "01JF8Z6Q3W9K4T2N7XH5R1BCDE",
  "kind": "sms",
  "source": {
    "package": "com.google.android.apps.messaging",
    "app_label": "Messages",
    "category": "msg",
    "conversation_key": "..."
  },
  "sender": "Bank",
  "title": "Bank",
  "body": "Your code is ******",
  "body_truncated": false,
  "posted_at": "2026-12-08T09:41:02+09:00",
  "posted_at_ms": 1796686862000,
  "captured_at_ms": 1796686862050,
  "sent_at_ms": 1796686862300,
  "attempt": 1,
  "flags": { "otp_detected": true, "masked": true, "content_hidden_by_os": false, "delayed": false },
  "rule": { "id": "...", "name": "All of Messages" },
  "device": { "name": "Pixel 9", "app_version": "0.1.0", "android_sdk": 36 }
}
```

`kind` is one of `sms`, `rcs`, or `app_notification`.

## Rules

Turning on an app creates an **All of {app}** rule, with OTP codes masked by default. Tap the app in **Apps**, or open **Home → Notification settings**, to change it.

### Easy settings

| Question | Choices |
|---|---|
| **Which notifications?** | **Send all**, or **Send only some**: those with at least one word you add. |
| **Any words to skip?** | Notifications with any of these words are not sent, even if they also have a word to send. |
| **Where should we look for this word?** | Set per word: **Anywhere** (title, message, and sender name), **Title only**, or **Message only**. |
| **What should we send?** | **Title and message**, or **Title only**. |
| **If there is a verification code?** | Hide the code, do not send, or send as it is. |

These choices are stored as ordinary rule conditions, so existing rules and backups keep working. A rule the easy settings cannot show opens in the expert settings instead, unchanged.

### Expert settings

| Setting | Behavior |
|---|---|
| **Conditions** | Match on package, sender, title, body, category, channel ID, or conversation, using equals, contains, starts/ends with, regex, and their negations. Conditions in a group are ANDed; groups are ORed. |
| **OTP handling** | **Mask** the code, **pass** it through, or **drop** the notification. |
| **Custom masks** | Regex find/replace applied to the body before sending. |
| **Exclude body** | Send metadata only. |
| **Cooldown** | Drop repeat matches inside the window. |
| **Delay before sending** | Delay the first attempt without merging events. |
| **Destination** | The webhook this rule sends to. |

> [!TIP]
> Webhook **send interval** and **quiet hours** delay delivery but never drop events. Rule **cooldown** does drop them.

## Architecture

```mermaid
flowchart LR
    A[NotificationListener] --> B[Normalizer]
    B --> C[RuleEngine]
    C -->|match| D[(Room DB<br/>encrypted queue)]
    C -->|no match| F[Filtered log]
    D --> E[Deliverer<br/>WorkManager]
    E -->|HTTPS| W[Webhook]
```

| Module | Contents |
|---|---|
| `:core` | Pure Kotlin: `Normalizer`, `RuleEngine`, `SafeRegex` (RE2J), `OtpMasker`, `Dedupe`, `Payload` / HMAC, `Backoff`, `Ulid` |
| `:app` | Android: `capture/` (listener), `pipeline/`, `delivery/` (OkHttp + WorkManager), `storage/` (Room, DataStore, `SecretBox`), `health/`, `ui/` (Compose), `theme/` |

**Stack**: Kotlin 2.0, Jetpack Compose (Material 3), Room, WorkManager, OkHttp, DataStore, kotlinx.serialization, RE2J.

## Building & Testing

### Requirements

- JDK 17
- Android SDK 36, build-tools 36.0.0
- `sdk.dir` in `local.properties` (gitignored)

### Commands

```bash
# Unit tests for the pure Kotlin core
./gradlew :core:test

# Debug APK + Android unit tests (Robolectric)
./gradlew :app:assembleDebug :app:testDebugUnitTest

# Lint
./gradlew :app:lintDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Build outputs and APKs are not committed.

### What the tests cover

- **`:core:test`**: rule evaluation, RE2J validation and fail-closed masking, dedupe keys, normalization, payload and HMAC, backoff limits.
- **`:app:testDebugUnitTest`**: end-to-end capture and delivery, onboarding order, URL and header validation, multi-rule body isolation, scheduling and cancellation, webhook deletion cleanup, import transactions, rotation state and secret sealing, navigation and `FLAG_SECURE` policy.

## Permissions

| Permission | Why |
|---|---|
| Notification listener | Read notifications from the apps you enable. |
| `INTERNET` | Send to your webhooks. |
| `POST_NOTIFICATIONS` | Show the local status notification and failure alerts. |
| `QUERY_ALL_PACKAGES` | List installed apps so you can pick which ones to forward (sideload only). |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Optional Doze exemption, requested from Diagnostics. |

## License

The bundled font is **Pretendard 1.3.9**, licensed under the SIL Open Font License 1.1. See `NOTICE-PRETENDARD.txt`, `app/src/main/assets/licenses/`, or the in-app **About** screen.

Design and review notes are in [`docs/`](docs/).
