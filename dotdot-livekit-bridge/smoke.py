#!/usr/bin/env python3
import argparse
import asyncio
import json
import os
import struct
import wave
from pathlib import Path

from livekit import rtc

from bridge import CONTROL_TOPIC, OUTPUT_TRACK, SAMPLES, STATE_TOPIC, room_token


async def smoke(prompt_path, reply_path):
    with wave.open(str(prompt_path), "rb") as wav:
        if (wav.getframerate(), wav.getnchannels(), wav.getsampwidth()) != (16000, 1, 2):
            raise ValueError("The prompt must be a 16 kHz mono 16-bit PCM WAV")
        prompt = wav.readframes(wav.getnframes())

    room_name = os.environ.get("LIVEKIT_ROOM", "dot-voice")
    client_id = os.environ.get("LIVEKIT_CLIENT_IDENTITY", "dot-client")
    bridge_id = os.environ.get("LIVEKIT_BRIDGE_IDENTITY", "dot-bridge")
    room = rtc.Room()
    source = rtc.AudioSource(16000, 1, queue_size_ms=80)
    status = asyncio.Queue()
    send_prompt = asyncio.Event()
    prompt_finished = asyncio.Event()
    reply = bytearray()
    receivers = set()

    @room.on("data_received")
    def on_data(packet):
        if packet.topic == STATE_TOPIC and packet.participant and packet.participant.identity == bridge_id:
            event = json.loads(packet.data)
            print(f"LiveKit state: {event}", flush=True)
            status.put_nowait(event)

    async def collect(track):
        stream = rtc.AudioStream.from_track(track=track, sample_rate=16000, num_channels=1, frame_size_ms=20)
        try:
            async for event in stream:
                if send_prompt.is_set():
                    reply.extend(event.frame.data.cast("B"))
        finally:
            await stream.aclose()

    @room.on("track_subscribed")
    def on_track(track, publication, participant):
        if participant.identity == bridge_id and publication.name == OUTPUT_TRACK and isinstance(track, rtc.RemoteAudioTrack):
            receivers.add(asyncio.create_task(collect(track)))

    async def publish_prompt():
        clock = asyncio.get_running_loop()
        frame_bytes = SAMPLES * 2
        offset = 0
        silence = bytes(frame_bytes)
        deadline = clock.time()
        while True:
            pcm = silence
            if send_prompt.is_set() and offset < len(prompt):
                pcm = prompt[offset:offset + frame_bytes].ljust(frame_bytes, b"\0")
                offset += frame_bytes
                if offset >= len(prompt):
                    prompt_finished.set()
            await source.capture_frame(rtc.AudioFrame(pcm, 16000, 1, SAMPLES))
            deadline = max(deadline + 0.02, clock.time())
            await asyncio.sleep(max(0, deadline - clock.time()))

    async def control(action):
        await room.local_participant.publish_data(
            json.dumps({"action": action}), reliable=True, topic=CONTROL_TOPIC,
            destination_identities=[bridge_id],
        )

    async def wait_for_state(states, timeout):
        async with asyncio.timeout(timeout):
            while True:
                event = await status.get()
                if event["state"] == "error":
                    raise RuntimeError(f"Bridge returned {event}")
                if event["state"] in states:
                    return

    sending = None
    try:
        await asyncio.wait_for(room.connect(
            os.environ["LIVEKIT_URL"], room_token(room_name, client_id),
            rtc.RoomOptions(single_peer_connection=False),
        ), 20)
        if bridge_id not in room.remote_participants:
            raise RuntimeError("The bridge participant is absent")
        track = rtc.LocalAudioTrack.create_audio_track("smoke-mic", source)
        await room.local_participant.publish_track(track, rtc.TrackPublishOptions(
            source=rtc.TrackSource.SOURCE_MICROPHONE, dtx=False,
        ))
        sending = asyncio.create_task(publish_prompt())
        for attempt in range(6):
            await control("status")
            try:
                await wait_for_state({"idle"}, 1.5)
                break
            except TimeoutError:
                if attempt == 5:
                    raise
        await control("start")
        await wait_for_state({"listening", "speaking"}, 65)
        send_prompt.set()
        await asyncio.wait_for(prompt_finished.wait(), len(prompt) / 32000 + 6)
        await asyncio.sleep(14)
        await control("stop")
        await wait_for_state({"idle"}, 8)
        if sending.done():
            sending.result()
    finally:
        for task in receivers:
            task.cancel()
        if sending is not None:
            sending.cancel()
            receivers.add(sending)
        await asyncio.gather(*receivers, return_exceptions=True)
        try:
            await room.disconnect()
        finally:
            await source.aclose()

    peak = max((abs(sample) for (sample,) in struct.iter_unpack("<h", reply)), default=0)
    if len(reply) < 32000 or peak < 500:
        raise RuntimeError(f"Insufficient audio returned from LiveKit: bytes={len(reply)}, peak={peak}")
    with reply_path.open("xb") as output, wave.open(output, "wb") as wav:
        wav.setparams((1, 2, 16000, 0, "NONE", "not compressed"))
        wav.writeframes(reply)
    print(f"LiveKit reply: {len(reply) / 32000:.2f} s, PCM peak {peak}, {reply_path}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Verify a real Dotdot call through the private LiveKit room.")
    parser.add_argument("prompt", type=Path)
    parser.add_argument("reply", type=Path)
    args = parser.parse_args()
    asyncio.run(smoke(args.prompt, args.reply))
