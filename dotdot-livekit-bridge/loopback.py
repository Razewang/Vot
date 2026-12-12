"""Local integration test with a real LiveKit server and a synthetic Dotdot echo peer."""
import argparse
import asyncio
import json
import math
import os
from pathlib import Path
import secrets
import struct
import tempfile
import wave

from websockets.asyncio.server import serve

import bridge
import smoke


async def check(server):
    # These credentials exist only for this isolated test process.
    key, secret = secrets.token_hex(8), secrets.token_hex(32)
    token = secrets.token_hex(24)
    os.environ.update(
        LIVEKIT_URL="ws://127.0.0.1:17880", LIVEKIT_API_KEY=key, LIVEKIT_API_SECRET=secret,
        LIVEKIT_ROOM="dot-voice", LIVEKIT_CLIENT_IDENTITY="dot-client",
        LIVEKIT_BRIDGE_IDENTITY="dot-bridge", DOTDOT_TOKEN=token,
    )
    stopped = asyncio.Event()
    frames = 0

    async def echo(ws):
        nonlocal frames
        if ws.request.path != "/ws" or ws.request.headers.get("Authorization") != f"Bearer {token}":
            raise RuntimeError("Unexpected Dotdot connection")
        hello = json.loads(await ws.recv())
        if hello.get("audio_format") != bridge.PCM_FORMAT or hello.get("protocol_version") != 1:
            raise RuntimeError("Invalid handshake")
        await ws.send(json.dumps(dict(type="welcome", session_state="idle",
                                      protocol_version=1, audio_format=bridge.PCM_FORMAT)))
        if json.loads(await ws.recv()).get("action") != "start":
            raise RuntimeError("Expected start")
        await ws.send('{"type":"state","state":"listening"}')
        async for packet in ws:
            if isinstance(packet, bytes):
                if len(packet) != 645 or packet[0] != 1:
                    raise RuntimeError("Invalid microphone frame")
                frames += 1
                await ws.send(bytes([2]) + packet[1:])
            elif json.loads(packet).get("action") == "stop":
                stopped.set()
                return

    with tempfile.TemporaryDirectory() as temp:
        prompt, reply = Path(temp) / "tone.wav", Path(temp) / "reply.wav"
        with wave.open(str(prompt), "wb") as wav:
            wav.setparams((1, 2, 16000, 0, "NONE", ""))
            wav.writeframes(b"".join(struct.pack("<h", int(8000 * math.sin(i * 0.12))) for i in range(32000)))
        async with serve(echo, "127.0.0.1", 0) as peer:
            port = peer.sockets[0].getsockname()[1]
            os.environ["DOTDOT_URL"] = f"ws://127.0.0.1:{port}/ws"
            process = await asyncio.create_subprocess_exec(
                str(server.resolve(strict=True)), "--bind", "127.0.0.1", "--node-ip", "127.0.0.1",
                "--port", "17880", "--rtc.tcp_port", "17881", "--udp-port", "17882",
                "--rtc.enable_loopback_candidate",
                env={"PATH": os.environ.get("PATH", ""), "SystemRoot": os.environ.get("SystemRoot", ""),
                     "LIVEKIT_KEYS": f"{key}: {secret}"},
            )
            worker = None
            try:
                for _ in range(50):
                    if process.returncode is not None:
                        raise RuntimeError("LiveKit exited before the test")
                    try:
                        _, writer = await asyncio.open_connection("127.0.0.1", 17880)
                        writer.close()
                        await writer.wait_closed()
                        break
                    except OSError:
                        await asyncio.sleep(0.1)
                else:
                    raise TimeoutError("LiveKit startup timed out")
                worker = asyncio.create_task(bridge.serve("dot-voice", "dot-client", "dot-bridge"))
                await asyncio.sleep(2)
                if worker.done():
                    worker.result()
                    raise RuntimeError("Bridge exited before test")
                await asyncio.wait_for(smoke.smoke(prompt, reply), 50)
                await asyncio.wait_for(stopped.wait(), 4)
                print(f"PASS: {frames} frames relayed, reply signal verified, stop received")
            finally:
                if worker:
                    worker.cancel()
                    await asyncio.gather(worker, return_exceptions=True)
                if process.returncode is None:
                    process.terminate()
                    await process.wait()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server", type=Path, help="Path to livekit-server 1.14.0")
    asyncio.run(check(parser.parse_args().server))
