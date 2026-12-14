# <img src="docs/media/dot-voice.svg" width="40" align="absmiddle" alt=""> Dot Voice

[简体中文](README.md) · **English** · [Download APK](https://github.com/Razewang/Vot/releases) · [Host the bridge](dotdot-livekit-bridge/README.en.md)

Hold the power button on an unlocked Android phone to call your dot. Choose the official ChatGPT app or a self-hosted Dotdot backend. The voice orb responds to audio, while the compact island keeps call controls at the top of the screen.

## Choose a connection

| | Official ChatGPT (default) | Self-hosted Dotdot |
| --- | --- | --- |
| Best for | People who can already call their dot in the mobile app | People running their own transport and voice backend |
| Call path | Dot Voice opens ChatGPT and presses Call | Android → LiveKit → [Python bridge](dotdot-livekit-bridge/README.en.md) → Dotdot, or a direct WebSocket to Dotdot |
| Setup | Signed-in ChatGPT and the auto-dial accessibility service | Your own WSS endpoint and a short-lived JWT or another supported credential |
| Audio control | ChatGPT manages the microphone, playback, headset and call history | Dot Voice manages phone audio, the server manages the session |
| Animation source | Optional Shizuku levels, with a breathing animation by default | PCM audio from the call tracks, without Shizuku |

Dot Voice is an independent Android client for Android 7.0 and newer. Official mode also depends on ChatGPT's device requirements, account access and UI. The app uses Simplified Chinese when Chinese is the primary system language and English otherwise. In **Settings → App → Language**, choose **System default**, **简体中文** or **English**.

## Call through the official app

1. Sign in to ChatGPT. Open your dot, grant ChatGPT microphone access and verify that the phone icon starts a call.
2. In Dot Voice, open Settings (设置) → ChatGPT (官方 ChatGPT) → Auto-dial (自动拨号). Enable **Dot Voice auto-dial** (Dot Voice 自动拨号) in Android accessibility settings.
3. Select Dot Voice as your default digital assistant (默认数字助理). Assign the power-button long press to the system assistant, or use another assistant gesture supported by your device.
4. Press Start call (开始通话) on the home screen once. If Android asks whether Dot Voice may open ChatGPT, choose Always allow. Xiaomi HyperOS may also require App info → Permissions → Other permissions → Display pop-up windows while running in the background (后台弹出界面).
5. To mute, unmute and hang up from the overlay, allow ChatGPT call notifications and grant Dot Voice notification access through Call controls (通话控制).

Invoke the assistant from the launcher or another app. **ChatGPT does not need to be running.** Its screen appears during setup of the call. Cold launch after a force-stop was tested on one HyperOS device. The system decides which gestures invoke the assistant. Lock-screen activation is outside the scope of this app.

**How auto-dial works**

Dot Voice targets [the Dot link](https://chatgpt.com/dots) at `com.openai.chatgpt`. It waits up to 18 seconds for the selected Dot tab and a unique Call button, then attempts one click. Leaving ChatGPT once it comes to the foreground cancels the pending action. Tap the phone icon manually if the UI, language or account differs. Invoking the assistant again during a call brings back its controls.

### Return after dialing (0.4.3+, off by default)

In official mode, grant notification access and enable Return after dialing (拨号后自动返回). When the new ChatGPT call notification arrives, a request started from Home returns to Home. A request from an app tries to restore the same task. Calls from the Dot Voice home screen return to Dot Voice. The app skips the switch if ChatGPT was already in front, the call failed, the phone locked or you switched elsewhere.

If Shizuku is authorized, auto-return uses `dumpsys -t 1 activity top-resumed` at launch and on return to check the foreground package, task ID and Home status. This is independent of audio metering. No history is stored. Without Shizuku the accessibility window supplies only the package name, and reopening the launcher entry may not restore the exact page. If detection fails, ChatGPT stays visible.

On devices advertising freeform support, Try a smaller window (尝试小窗启动) requests compact launch bounds and a scale-up transition. Android may ignore either request. ChatGPT can still briefly appear full screen on HyperOS. The app does not force an always-on-top window.

### Hands-free calls and media volume

In official mode on Android 12+, enable 默认扬声器 (Speaker by default) with auto-dial and call controls. Once ChatGPT posts the new call notification, Dot Voice tries its native audio button once before returning, only when the earpiece is active and no external output is detected. This still uses call volume. Headsets, manual choices, unknown routes and unavailable controls are left alone. The app does not change volume levels.

In self-hosted mode, choose 音频输出 (Audio output) → 通话音 (Call, default) or 媒体音 (Media). The selection applies to the next LiveKit or WebSocket call. Media uses the system media volume and output route with voice capture. Android selects the input device. Choose Call when you need the Bluetooth headset microphone.

## Choose how the call looks

Toggle Dynamic Island (灵动岛) in Settings → App (应用). Both styles use the Android assistant window without a separate draw-over-other-apps permission.

| Voice orb · Island off | Island · Island on |
| --- | --- |
| The sphere breathes every 4.4 seconds at rest. Microphone activity expands the whole orb by up to an additional 13%. Both ribbons twist and ripple together with the reply. Color does not identify a speaker. | The card collapses after a few seconds. Tap the capsule to reopen it. Choose automatic, large or small sizing, or move it below the status bar to clear a camera cutout or system icons. |
| In official mode the assistant panel covers the native controls and offers audio routing, hang-up and mute. The arrow in the upper right hides the panel while the call continues. | Official mode uses a custom capsule. Self-hosted mode also offers system Live Updates on compatible Android 16+ devices. If Android declines to promote the notification, the orb returns. |

### How audio drives the animation

**Official mode**

Shizuku audio animation (Shizuku 音量律动) is off by default. Start [Shizuku](https://shizuku.rikka.app/), enable the toggle and authorize Dot Voice. An ADB-started Shizuku service needs to be restarted after a reboot. The toggle stops polling. Revoke access in the Shizuku manager.

- While a Dot call notification is active and the orb or expanded card is visible, Dot Voice runs the fixed read-only command `dumpsys -t 1 media.audio_flinger` about five times a second. It pauses with the screen off and stops when the call ends.
- The app checks AudioFlinger's 50 ms power history for input and output threads with one active track owned by ChatGPT. It skips shared mixes, stale readings and unrecognized formats. It uses the second-highest of up to four recent input bins and an adaptive noise gate to reject brief spikes. The output uses the peak. Animation is smoothed between updates and ignores microphone input while muted.
- These levels are estimates. Echo cancellation, noise suppression and automatic gain control can be present, but the measurement point varies by device. Ring tones or sudden noise can trigger motion. The meter cannot identify speakers. Missing data leaves the default animation intact.

**Self-hosted mode**

LiveKit supplies PCM through local microphone and remote reply track callbacks. Direct WebSocket mode uses the outgoing and incoming PCM frames. Dot Voice computes RMS from 16-bit samples at intervals of at least 24 ms and maps approximately −55 to −10 dBFS to animation intensity. Input controls scale and playback drives the ribbons.

## Connect your own server

Follow the [bridge setup guide](dotdot-livekit-bridge/README.en.md) to prepare Dotdot and LiveKit. In Settings → Calling method (通话方式), choose Self-hosted (自建服务). No shared server or account is provided.

| Option | What to enter |
| --- | --- |
| LiveKit JWT | Your LiveKit WSS signaling URL and a short-lived server-issued `dot-client` JWT. The default room is `dot-voice`. |
| LiveKit passphrase | Your own HTTPS token endpoint and passphrase. The client sends an empty POST with HTTP Basic username `dot` and expects `{"url":"wss://…","token":"…"}`. The bridge includes a token CLI. Deploy the HTTP endpoint separately. |
| WebSocket | Your direct `wss://…/ws` Dotdot URL and Bearer token. This path works without LiveKit or the Python bridge. |

Grant Dot Voice microphone access. Notifications let you return to the call or hang up. Select the phone microphone or a Bluetooth calling device. Bluetooth selection requires Nearby devices on Android 12+. End the current call before switching transports because Dotdot handles one active session at a time.

## Permissions and privacy

- **Accessibility** looks for ChatGPT controls when you request a call or press the audio button. Dot Voice does not log chat text.
- **Notification access** covers all notifications. The app uses ChatGPT call notifications on `codex_realtime_voice` and their actions. Use native controls when the notification is unavailable.
- **Shizuku** grants broad shell privileges. Dot Voice does not record audio through this feature, save diagnostics or upload them. Self-hosted calls send audio to your configured server.
- Short-lived JWTs are held in process memory. Saved passphrases and Bearer tokens are encrypted using Android Keystore. Keep LiveKit API keys on the server.

## Install and build

When a signed APK is published, get it from [Releases](https://github.com/Razewang/Vot/releases) and check `SHA256SUMS.txt`. Release and debug keys differ. Android rejects an in-place update across signing keys. Uninstalling erases local settings.

Use JDK 17, Android SDK 36 and Build Tools 36.0.0. From the repository root run

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

On Windows use `gradlew.bat`. The debug build is in `app/build/outputs/apk/debug/app-debug.apk`. [GitHub Actions](.github/workflows/android.yml) also tests the bridge. See the [release guide](docs/RELEASING.md) for signing and drafts.

## Credits and license

This project acknowledges the [LINUX DO community](https://linux.do/) as a place for discussion and feedback.

Based on the [LiveKit Android starter](https://github.com/livekit-examples/agent-starter-android) and compatible with [Dotdot](https://github.com/buddyh/dotdot). The Android Canvas orb takes visual inspiration from [VoiceOrbs](https://voiceorbs.vercel.app/orbs/siri-sheet) and adapts parts of [SiriORB](app/src/main/assets/licenses/siri-orb.txt) and [AndroidLiquidGlass](app/src/main/assets/licenses/android-liquid-glass.txt). See the [MIT license](LICENSE) and the upstream notices. This project is independent of OpenAI.
