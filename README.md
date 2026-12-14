# <img src="docs/media/dot-voice.svg" width="40" align="absmiddle" alt=""> Dot Voice

**简体中文** · [English](README.en.md) · [下载 APK](https://github.com/Razewang/Vot/releases) · [自建语音桥](dotdot-livekit-bridge/README.md)

解锁手机，长按电源键，呼叫你的 Dot。可以让官方 ChatGPT 接管通话，也可以连接自己部署的 Dotdot。通话中，光带球随声音变化，灵动岛可以把静音、挂断留在屏幕顶部。

界面默认跟随系统首选语言。中文显示简体中文，其他语言显示英文。可在「设置 → 应用 → 语言」切换为简体中文、English 或跟随系统。

## 选一种接入方式

| | 官方 ChatGPT（默认） | 自建 Dotdot |
| --- | --- | --- |
| 适合谁 | 已经能在 ChatGPT 手机端给 Dot 打电话 | 希望自己管理传输、服务器与通话后端 |
| 通话路径 | Dot Voice 打开 ChatGPT 并点按通话 | Android → LiveKit → [Python 语音桥](dotdot-livekit-bridge/) → Dotdot，也可直连 Dotdot WebSocket |
| 所需配置 | 已登录的 ChatGPT、自动拨号无障碍服务 | 自己的 WSS 地址和短期 JWT，或其他受支持凭据 |
| 谁管理音频 | ChatGPT 管理麦克风、播放、耳机和通话记录 | Dot Voice 管理手机音频，服务器负责后端会话 |
| 动画数据 | 可选 Shizuku 电平，无授权时保留呼吸动画 | 从通话音轨直接计算音量，无需 Shizuku |

Dot Voice 是独立 Android 客户端，支持 Android 7.0 及以上。官方模式还取决于 ChatGPT 的系统要求、账号权限和当前界面。应用界面以简体中文为主。

## 用官方 ChatGPT 呼叫

1. 在官方 ChatGPT 中登录，先确认能进入 Dot 对话，点右上角电话并成功通话。麦克风权限授予 ChatGPT。
2. 打开 Dot Voice 的「设置 → 官方 ChatGPT → 自动拨号」，在系统无障碍设置中启用「Dot Voice 自动拨号」。
3. 在「默认数字助理」选中 Dot Voice。把手机的长按电源键手势分配给系统数字助理，也可以使用系统提供的其他助理手势。
4. 首次从首页点「开始通话」。如果系统询问是否允许 Dot Voice 打开 ChatGPT，可选择「始终允许」。小米 HyperOS 还需在「应用信息 → 权限管理 → 其他权限」允许「后台弹出界面」。
5. 要使用浮层静音、恢复麦克风和挂断，请允许 ChatGPT 发送通话通知，并在 Dot Voice「通话控制」中授予通知使用权。

日常使用时从桌面或其他应用长按即可，**无需预先打开 ChatGPT**。启动时会看到 ChatGPT 页面。已在一台 HyperOS 手机上测试强制停止 ChatGPT 后发起通话。长按能否触发由手机系统决定，本项目没有实现锁屏唤醒。

**自动拨号的边界**　应用将 [Dot 链接](https://chatgpt.com/dots) 定向交给 `com.openai.chatgpt`，在最多 18 秒内查找选中的 Dot 标签和唯一的通话按钮，只尝试拨打一次。切离已经打开的 ChatGPT 会取消待拨请求。若页面布局、语言或账号不匹配，可手动点电话。通话中再次长按可恢复控制浮层。

### 拨号后自动返回（0.4.3 起，默认关闭）

在「设置 → 官方 ChatGPT」开启「通话控制」和「拨号后自动返回」。长按唤起时只临时记住原来的应用。收到本次拨号的 ChatGPT 通话通知后，来自桌面的请求返回桌面，来自应用的请求优先恢复原任务。从 Dot Voice 首页发起时返回 Dot Voice。如果原来就在 ChatGPT 内、拨号未成功、已切到其他应用或手机已锁定，则不主动切换。

已授予 Shizuku 权限时，自动返回会独立于音量开关，在唤起与返回时通过 `dumpsys -t 1 activity top-resumed` 读取前台包名、任务号和桌面类型，不持久化。无 Shizuku 时使用无障碍窗口的包名，尝试通过桌面入口恢复应用，具体页面由系统决定。识别失败时保留 ChatGPT 页面。

支持自由窗口的设备还会显示「尝试小窗启动」。应用向系统请求较小的启动尺寸和缩放过渡，系统可能忽略。HyperOS 实测可能仍短暂全屏。该选项不会强制开启置顶浮窗。

### 免提与媒体音量

官方模式下，Android 12 及以上可以在「设置 → 官方 ChatGPT」开启「默认扬声器」。需启用自动拨号和通话控制。收到这次拨号的通话通知后，仅当系统确认使用听筒且未检测到外接音频设备时，尝试点按一次 ChatGPT 的音频按钮，再自动返回。仍使用通话音量。已接耳机、手动切换、系统路由不明或按钮不可用时，不强制切换。此功能不调整系统音量。

在「自建服务 → 音频输出」中，默认使用通话音，可选媒体音，下一次通话生效。媒体音使用系统媒体音量和默认输出，保留语音采集，麦克风路由由系统决定。若需指定蓝牙通话麦克风，请选择通话音。LiveKit 和 WebSocket 均支持该设置。

## 两种显示方式

在「设置 → 应用 → 灵动岛」切换。两种样式都使用系统助理窗口，无需单独授予悬浮窗权限。

| 光带球 · 关闭灵动岛 | 灵动岛 · 开启灵动岛 |
| --- | --- |
| 安静时球体约每 4.4 秒呼吸一次。你的声音使整球放大，最大额外放大约 13%。Dot 回复时两条光带同时颤动、折叠。颜色不区分说话人。 | 顶部卡片在数秒后收起，点按胶囊可重新展开。支持自动、大岛、小岛，以及移到状态栏下方以避让开孔或系统图标。 |
| 官方模式的控制面板覆盖原生按钮区，可切换音频、挂断、静音。右上角箭头收起面板，通话继续。 | 官方模式用自绘胶囊。自建模式还可选 Android 16 及以上的系统实时通知，系统未提升通知时回到光带球。 |

### 音量如何驱动动画

**官方模式**　默认关闭「Shizuku 音量律动」。先在手机上启动 [Shizuku](https://shizuku.rikka.app/)，再打开此开关并授权。通过 ADB 启动的服务在重启后需要重新启动。关闭开关停止采样，撤销授权请到 Shizuku 管理器。

- 仅在收到 Dot 通话通知且显示光带球或展开的卡片时，以约 5 次/秒运行固定只读命令 `dumpsys -t 1 media.audio_flinger`。熄屏暂停，挂断后停止。
- 从 AudioFlinger 的 50 毫秒功率历史中筛选只有一条活动轨道、且归属 ChatGPT 的输入和输出线程。跳过共享混音、旧数据和不匹配的格式。最近四个采样片段中，输入取次高值并通过动态噪声门，输出取峰值。动画在采样之间平滑过渡，静音后忽略麦克风。
- 电平是近实时估计。部分设备有原生回声消除、降噪和自动增益，但诊断采样点与处理顺序因系统而异。突发噪声和呼叫提示音也可能触发动画，不能据此识别说话人。系统没有兼容数据时保留基础动画。

**自建模式**　LiveKit 从本地麦克风和远端回复轨的 PCM 回调取样。WebSocket 从发送和接收的 PCM 帧取样。客户端以约 24 毫秒的最小间隔计算 16 位 PCM 均方根音量，将约 −55 至 −10 dBFS 映射到动画强度。麦克风和回复分别控制缩放与光带。

## 用自己的 Dotdot 服务

先按 [桥接组件部署指南](dotdot-livekit-bridge/README.md) 准备 Dotdot 和 LiveKit，再选择「设置 → 通话方式 → 自建服务」。仓库不提供共享服务器或账号。

| 选项 | 配置 |
| --- | --- |
| LiveKit JWT | 填写自己的 LiveKit WSS 信令地址和服务器签发的 `dot-client` 短期 JWT。默认房间为 `dot-voice`。 |
| LiveKit 口令 | 填写自己实现的 HTTPS 授权接口和口令。客户端发送空 POST，使用 HTTP Basic 用户名 `dot`，接口应返回 `{"url":"wss://…","token":"…"}`。本仓库提供签发命令，不含该 HTTP 接口。 |
| WebSocket | 填写直达 Dotdot 的 `wss://…/ws` 地址和 Bearer token。使用这种方式时无需 LiveKit 或 Python 语音桥。 |

授予 Dot Voice 麦克风权限后开始通话。通知用于返回或挂断。可选手机麦克风或蓝牙通话设备，Android 12 及以上选择蓝牙时需要附近设备权限。Dotdot 同时处理一个活动会话，切换传输方式前先挂断。

## 权限与隐私

- **无障碍**仅在主动发起呼叫或点按音频时查找 ChatGPT 的对应控件。应用不记录聊天文本。
- **通知使用权**覆盖所有通知。代码只使用 ChatGPT 的 `codex_realtime_voice` 通话通知及其操作。通知不可用时使用原生控制。
- **Shizuku** 授权范围为 Shell，能力超过读取电平本身。Dot Voice 不通过该功能录音，也不存储或上传诊断输出。自建模式会按所选传输路径向服务器发送通话音频。
- 短期 JWT 仅保存在当前进程。勾选保存口令或 Bearer token 后由 Android Keystore 加密。LiveKit API 密钥只应存放在服务器上。

## 安装与构建

正式包发布后，从 [Releases](https://github.com/Razewang/Vot/releases) 获取正式签名 APK 并核对 `SHA256SUMS.txt`。正式版和调试版签名不同，不能互相覆盖。卸载会清除本地设置，请先确认可以重新配置。

使用 JDK 17、Android SDK 36、Build Tools 36.0.0。在仓库根目录运行：

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Windows 使用 `gradlew.bat`。输出为 `app/build/outputs/apk/debug/app-debug.apk`。[GitHub Actions](.github/workflows/android.yml) 还会运行桥接测试。正式构建和草稿发布见 [发布说明](docs/RELEASING.md)。

## 致谢与许可

本项目认可 [LINUX DO 社区](https://linux.do/)，感谢社区提供交流与反馈的空间。

基于 [LiveKit Android starter](https://github.com/livekit-examples/agent-starter-android)，与 [Dotdot](https://github.com/buddyh/dotdot) 配合使用。音频球在 Android Canvas 上绘制，参考 [VoiceOrbs](https://voiceorbs.vercel.app/orbs/siri-sheet)，并改编了 [SiriORB](app/src/main/assets/licenses/siri-orb.txt) 和 [AndroidLiquidGlass](app/src/main/assets/licenses/android-liquid-glass.txt) 的部分实现。遵循 [MIT](LICENSE) 及各上游许可。本项目与 OpenAI 无隶属关系。
