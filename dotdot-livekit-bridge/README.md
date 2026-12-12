# Dotdot ↔ LiveKit 语音桥

**简体中文** · [English](README.en.md) · [Android 客户端](https://github.com/Razewang/Vot)

这个 Python 进程让手机通过 LiveKit 加入一个私有 Dotdot 会话。每个桥接实例服务一个客户端。使用手机上的官方 ChatGPT 模式时，可以跳过整个组件。

```text
Dot Voice (dot-client)  ← WebRTC →  LiveKit  ← WebRTC →  bridge.py (dot-bridge)
                                                             ↕ WebSocket v1
                                                        Dotdot → Dot
```

## 准备服务

- 需要 Python 3.11+、一个可用的 LiveKit 项目或自建服务器，以及已登录的 [Dotdot](https://github.com/buddyh/dotdot) 后端。压缩包不包含这两个服务。
- 在 Linux 主机按 Dotdot 文档准备 PipeWire、浏览器和登录会话。依次执行 `dotdot init`、`dotdot login`、`dotdot doctor --check-selectors` 和 `dotdot bridge`。手机充当语音终端，无需部署 Echo 卫星。
- 建议同机运行 Python 桥与 Dotdot。在 Dotdot 的 `config.local.toml` 中将 `[bridge]` 的 `host` 设为 `127.0.0.1`，端口设为 `8765`。在其配置目录的 `.env` 中找到 `DOTDOT_TOKEN`。跨主机请使用可信的 WSS 和受限网络。
- 手机需要连接 LiveKit 的 WSS 信令端点，并能访问对应 WebRTC 媒体端口。使用专用私有房间，不向其他人签发相同身份的凭据。

## 运行

从仓库或压缩包进入 `dotdot-livekit-bridge` 目录。以下命令使用 Bash。

```sh
python3 -m venv .venv
.venv/bin/python -m pip install --only-binary=:all: -r requirements.txt
.venv/bin/python -m pip check
.venv/bin/python -B -m unittest discover -v
umask 077
cp -n bridge.env.example bridge.env
chmod 600 bridge.env
```

编辑自己创建的 `bridge.env`，按 [示例](bridge.env.example) 填写各项。文件只应包含可信的变量赋值。再运行

```sh
set -a
source ./bridge.env
set +a
.venv/bin/python -B bridge.py serve
```

看到 `Joined LiveKit room` 和 `published dot-reply` 后，在同目录打开另一个终端签发手机凭据。

```sh
set -a
source ./bridge.env
set +a
.venv/bin/python -B bridge.py client-token
```

在手机选择「自建服务 → LiveKit JWT」，填入 `LIVEKIT_URL` 和刚签发的 JWT。默认有效期为 10 分钟，建议临用前签发。仅将 JWT 交给手机，不要分发 API 密钥或把完整令牌贴到日志、截图、Issue 中。此组件不提供 HTTP 口令签发服务。

| 配置项 | 用途 |
| --- | --- |
| `LIVEKIT_URL` | 自己的 `wss://` 地址。若桥使用内网地址，手机填写同一个项目的外部 WSS 地址。 |
| `LIVEKIT_API_KEY`、`LIVEKIT_API_SECRET` | 同一个 LiveKit 项目的服务器签名凭据。 |
| `LIVEKIT_ROOM` | 默认 `dot-voice`。桥与签发命令要使用同一房间。 |
| `LIVEKIT_CLIENT_IDENTITY`、`LIVEKIT_BRIDGE_IDENTITY` | 保留 `dot-client` 与 `dot-bridge`，Android 端使用固定桥身份。 |
| `DOTDOT_URL`、`DOTDOT_TOKEN` | 默认 `ws://127.0.0.1:8765/ws` 和 Dotdot 生成的 Bearer token。 |

### Linux Docker（可选）

```sh
docker build -t dotvoice-bridge:local .
docker run --rm --network host --env-file bridge.env dotvoice-bridge:local
# 在第二个终端签发 JWT
docker run --rm --env-file bridge.env dotvoice-bridge:local client-token
```

这里的 host 网络让容器访问同机回环端口。使用 Docker 时，环境文件请用不加引号的简单 `KEY=value` 行。镜像只打包程序和依赖，不包含环境文件。

## 验证与排查

- **本机回环**　下载可信的 LiveKit Server 1.14.0，在空闲的 17880–17882 端口运行 `.venv/bin/python -B loopback.py /path/to/livekit-server`。测试创建临时凭据，用模拟 Dotdot 端点回送合成音频，验证上行、下行和挂断，不登录 ChatGPT。
- **真实通话**　先断开手机。在加载了环境变量并运行桥的环境中，另开终端运行 `.venv/bin/python -B smoke.py prompt.wav reply.wav`。这会真正发起通话并保存回复，输入为 16 kHz、16 位单声道 PCM WAV，输出路径必须不存在。请使用非敏感音频。
- **无法接入**　检查 JWT 是否过期、项目和房间是否一致，以及桥是否在线。返回 `dotdot_busy` 时请先结束其他会话。只有信令成功、没有声音时检查 WebRTC 网络和麦克风权限。

## 协议

手机发布 microphone 音轨，桥发布 `dot-reply`。可靠数据主题 `dotdot.control` 接收 `start`、`stop`、`status` 和 `{"action":"mute","muted":true}` 等 JSON 动作。主题 `dotdot.state` 返回 `connecting`、`listening`、`speaking`、`idle` 或 `error`，部分事件附带 `code`。

Dotdot 侧使用 v1 握手。每帧 20 ms、16 kHz、16 位小端单声道，共 320 个样本，前缀为方向字节和 32 位大端序号。客户端离房、连接丢失、麦克风轨取消订阅或未静音时连续 15 秒收不到音频帧，桥会请求停止通话。桥与 LiveKit 断开后进程退出，可用进程管理器按失败重启。
