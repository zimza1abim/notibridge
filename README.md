# NotiBridge

NotiBridge reads messages, chats, and app notifications with a notification listener and forwards them to a webhook according to the apps and rules you choose. The package name is `app.notibridge` and the version is 0.1.0. The UI is in English.

Notification bodies are encrypted and stored only on the device. There is no telemetry. Only HTTPS addresses are accepted.

## Build

- JDK 17 (the app module emits Java 17 bytecode with the JDK that is running. This repository was set up with JDK 21 plus a JDK 17 toolchain)
- Android SDK 36, build-tools 36.0.0
- Put `sdk.dir` in `local.properties` (that file is gitignored)

```bash
./gradlew :core:test :app:testDebugUnitTest
./gradlew assembleDebug
```

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. Build outputs and APKs are not committed.

`targetSdk` is 36. Do not raise it to 37, because that picks up Android 17's delayed OTP notifications. `minSdk` is 34.

## Install on a Samsung phone

This app is not distributed through a store. Install the APK directly.

1. Copy `app-debug.apk` to the phone and install it. If Android asks about the source, allow this install only.
2. Open the app after install. Notification access does not turn on by itself. On the first screen, use **Open settings** to reach App info.
3. From the three dots at the top right of App info, turn on **Allow restricted settings**. The menu name can differ by One UI version. Return to the app and tap **I did this**.
4. On the next step, open the **Notification access** list and turn on NotiBridge.
5. In Battery, set this app to **Unrestricted**. Also remove it from **Sleeping apps**, and on a device with a lock, add it to **Never sleeping apps**. Check the menu names on the device.
6. The notification permission (`POST_NOTIFICATIONS`) is requested separately on first launch. It is used for local status notifications. Delivery still works if you deny it.
7. On the third screen, enter the URL and the key. Choose where the key is sent: **Authorization: Bearer**, **Custom header name**, or **Enter headers yourself**. Use **Send test** to check the status code, then tap **Start**.

After a force stop, the listener may not return until you open the app yourself. Conversation, sound, and silent notifications that are turned off in system settings never arrive, and this app cannot check whether those types are on.

## Webhook

**Webhook** on the home screen. The URL, the key, and where the key is sent are on one screen. The URL must be `https://`. HTTP is rejected before it touches the network.

- **Authorization: Bearer**: sends the key in `Authorization` with `Bearer ` in front. Grok Bot routine webhooks use this.
- **Custom header name**: type a header name and the key is sent under that name. Use the name the server expects, such as `X-Api-Key` or `X-Automation-Key`.
- **Enter headers yourself**: enter several names and values. Values marked secret are encrypted with the Keystore.
- Method (POST, PUT, PATCH) and HMAC are under **Advanced**. The body is `Content-Type: application/json`. A Content-Type you set yourself is kept.
- With HMAC on, `X-NB-Signature` is `v1=` plus hex(HMAC-SHA256(secret, `timestamp in seconds + "." + body bytes`)).
- Every delivery includes `Idempotency-Key` and `X-NB-Event-Id` (the same ULID) and `X-NB-Timestamp`.
- The body schema is `notibridge/1`. Kinds are `sms`, `rcs`, and `app_notification`.
- A 401 or 403 pauses that destination. Fix the key and turn it back on, and the queue continues.
- Past the hourly cap (60 by default), the original text is not sent. One bundled event with the count is sent instead.
- Cooldown and quiet hours delay delivery until that time. The wait-before-send setting does not merge events. It only delays the next attempt, because each event needs its own key.

A test send goes out in the foreground only while the destination screen is open. Every other HTTP call is drained by WorkManager.

## Apps and rules

Message-app packages are not selected by default. The Samsung Messages and Chat+ package names, and whether RCS bodies reach the listener, are not confirmed on a real device yet. Pick apps yourself, and mark each row as **General / Messages / Chat**. Messages go out as `sms`, and chat goes out as `rcs`.

Checking an app creates an `All of {app name}` rule. Digits that look like a 4–8 digit OTP are replaced with `[OTP]` by default.

## Tests

```bash
./gradlew :core:test :app:testDebugUnitTest
```

- `:core:test` covers rules (scope, AND/OR, priority, cooldown, OTP, invalid regex), dedupe keys, the payload and HMAC, and retry delays.
- `:app:testDebugUnitTest` is Robolectric. One notification from an allowed package becomes one POST to a local HTTPS mock server. Posting that notification again, or posting one from a package that is not allowed, still leaves a single request. The stored ciphertext does not contain the plaintext.

The mock server uses a test-only certificate. The app has no certificate bypass.

## Open questions

Still to confirm on a real device in phase 0.

1. Which package names Samsung Messages and Chat+ (RCS) post notifications under, and whether conversation notifications use MessagingStyle.
2. Whether end-to-end encrypted RCS notification bodies reach the listener unchanged on Android 17.
3. Whether OTP messages arrive as "Sensitive notification content hidden", and where One UI turns off enhanced notifications.
4. Whether Samsung posts the same message twice, once individually and once as a summary.
5. How many hours the listener stays connected after the screen turns off, without a foreground service.
6. What happens to the listener and the queue after a force stop.
7. The real One UI names for restricted settings, notification access, and battery menus.
8. Grok Bot routine webhook call limits, usage per call, and body size limits.
9. Final app name and package name. For now they are NotiBridge / `app.notibridge`.

## Where this differs from the design

- Message apps are not pre-checked. The user marks them.
- There is no SMS broadcast receiver. The only read path is the notification listener.
- The batch window delays delivery and does not merge events.
- First run is three steps: notification access, choosing apps, and the webhook. The notification permission is requested outside those steps. Restricted settings are one line of guidance on the allow-notifications screen.
- The OS does not report when restricted settings are done. It counts as done when you tap **I did this**, or when notification access is on.
- HTTP statuses treated as permanent failures are 400, 404, 405, 410, 413, 415, and 422. 409 and other 4xx responses are retried.
- Notifications from apps that are not allowed are recorded in the filter log by length only. They are not added to the activity list.
- The home numbers (today, pending, failed) are 32sp Bold to match the mockup. The type scale in the design notes does not include this size.
- Colors are `#0B0B0B`, off-white `#F4F1EA`, yellow `#F3E27A`, and mint `#A8E6CF`. Material You is off, and the accent is not placed in `ColorScheme.primary`. In light mode, yellow and mint are surfaces only and the text is black.

The font is Pretendard 1.3.9 and the files are unchanged. The full OFL text is on the About screen and in `app/src/main/assets/licenses/`.
