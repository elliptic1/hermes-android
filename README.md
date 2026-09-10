# Hermes Android Remote

A tiny, dependency-free Android shell that embeds the [Hermes](https://hermes-agent.nousresearch.com/docs)
dashboard — chat with your agent, resume sessions, and use a real terminal —
from your phone. It strips down to a single `WebView`, so there's no Compose,
no framework, and a ~2.5 MB APK.

Built for a personal, self-hosted workflow: your Hermes agent runs on a machine
on your network (often behind Tailscale/WireGuard), and this app is the remote
for it.

---

## Features

- **Single WebView shell** — presents the full Hermes dashboard and terminal.
- **Network-resilient** — instead of a black screen when the server is
  unreachable, it shows a plain-language status screen (no connection / server
  down / timeout), a **Retry** button, and **auto-reconnects** when your network
  comes back.
- **Special keys for the terminal** — mobile keyboards have no Tab, arrows, or
  Escape. A collapsible key bar (revealed via the **⌨** button) injects
  `Tab`, `Enter`, `Esc` and `↑ ↓ ← →` straight into the terminal.
- **Configurable server** — point the app at *your* Hermes server from the ⚙
  settings dialog, no rebuild needed. Per-build defaults come from
  `local.properties` (gitignored), so your real address never ships in the repo.
- **Deep-link friendly** — notification taps can open straight into the app.
- **Share images into a conversation** — pick "Hermes" from any app's share sheet, choose which conversation, add text, and send; the image is uploaded and dropped into that chat via the dashboard's own image endpoint.

---

## Requirements

| What | Version |
|------|---------|
| Android SDK | platform 36, build-tools 36.0.0 |
| JDK | 17 |
| Gradle | 8.11.1 (wrapper included) |
| A device/emulator | the instrumented tests run on-device |

## Build & install

```bash
# 1. (Optional) Set your Hermes server so debug builds default to it.
#    Add to local.properties (this file is gitignored):
hermes_host=192.168.1.50
hermes_port=9119

# 2. Build the debug APK
./gradlew :app:assembleDebug

# 3. Install (phone connected via adb, or wireless debugging)
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Without step 1 the app falls back to `192.168.0.100:9119` — but you can just set
the real address once from the **⚙** dialog inside the app.

### Configure at runtime (recommended)

Open the app → tap the **⚙** gear (bottom-left) → enter your Hermes server's
host/IP and port → **Save**. The choice is stored and survives restarts.

### Special keys

Tap the **⌨** button (bottom-right) to slide up the key bar with `Esc · Tab ·
Enter · ↑ ↓ ← →`. Tap a key to send it to whatever is focused — if focus is the
terminal it goes to the PTY; if focus is a text field it goes there. Use **Hide**
to collapse the bar.

### Share an image into a conversation

From any app, share an image and pick **Hermes**. The app shows a compose
screen: a preview of the image, a dropdown of your recent conversations, and an
optional text field. Tap **Send** — the image is uploaded to the server and
dropped into that conversation (typed into the terminal as `/image <path>` +
your text). Needs the device to be connected to your Hermes server.

---

## Server setup (the other half)

This app is only the client. The server is a Hermes instance bound to an address
your phone can reach, served with `hermes serve`, e.g. over Tailscale on
`http://100.x.y.z:9119`. See the Hermes docs for serving, auth, and the
approval-hook wiring if you want push notifications.

---

## How it's built

- `MainActivity.kt` — the whole shell: WebView, the LOADING/ONLINE/OFFLINE state
  machine, the special-keys bar, and the server settings dialog. Zero runtime
  dependencies — platform APIs only.
- `UrlRouter.kt` — pure host+port routing (dashboard stays in-app, everything
  else opens externally). The same IP on a different port is *not* the dashboard.
- `ServerConfig.kt` — per-install server address (runtime override else
  `BuildConfig` default).
- `ErrorCopy.kt` — maps WebView failure codes to human-readable messages.
- `Connectivity.kt` — the "is there a network at all?" predicate.

### Tests

The suite runs on a device/emulator (`./gradlew connectedDebugAndroidTest`) —
19 tests covering URL routing, error copy, connectivity, the offline→online
state transition, and the special-keys bar. Reaching the dashboard end-to-end
requires the test device to be on the same network as a live Hermes server.

---

## License

[MIT](LICENSE) © 2026 Todd Smith
