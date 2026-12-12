#!/usr/bin/env python3
import argparse
import asyncio
import contextlib
import json
import logging
import os
import signal
import struct
from datetime import timedelta

from livekit import api, rtc
from livekit.rtc.participant import PublishDataError
from websockets.asyncio.client import connect
from websockets.exceptions import WebSocketException


PCM_FORMAT = {"encoding": "pcm_s16le", "sample_rate": 16000, "channels": 1, "frame_ms": 20}
SAMPLES = 320
CONTROL_TOPIC = "dotdot.control"
STATE_TOPIC = "dotdot.state"
OUTPUT_TRACK = "dot-reply"
MIC_TIMEOUT = 15
LOG = logging.getLogger("dotdot-livekit")


def room_token(room_name, identity, *, bridge=False, client_days=None):
    grants = api.VideoGrants(
        room_join=True, room=room_name, can_subscribe=True, can_publish=True,
        can_publish_data=True, can_publish_sources=["microphone"],
    )
    ttl = timedelta(days=client_days) if client_days else timedelta(minutes=10)
    return (
        api.AccessToken().with_identity(identity).with_grants(grants)
        .with_ttl(timedelta(hours=1) if bridge else ttl).to_jwt()
    )


def dotdot_message(socket, kind, **fields):
    return socket.send(json.dumps({"type": kind, **fields}))


class CallError(Exception):
    pass


class Bridge:
    def __init__(self, room, audio_out, client_identity, dotdot_url, dotdot_token):
        self.room = room
        self.audio_out = audio_out
        self.client_identity = client_identity
        self.dotdot_url = dotdot_url
        self.dotdot_token = dotdot_token
        self.microphone = None
        self.microphone_ready = asyncio.Event()
        self.call = None
        self.abort_reason = None
        self.muted = False
        self.socket = None
        self.state = "idle"
        self.state_code = None
        self.finished = asyncio.Event()
        self.controls = asyncio.Queue(maxsize=32)

        room.on("track_subscribed", self.on_track_subscribed)
        room.on("track_unsubscribed", self.on_track_unsubscribed)
        room.on("participant_disconnected", self.on_participant_disconnected)
        room.on("connection_quality_changed", self.on_quality_changed)
        room.on("data_received", self.on_data)
        room.on("reconnecting", lambda: self.abort_session("livekit_reconnecting"))
        room.on("disconnected", lambda *_: self.finished.set())

    def on_track_subscribed(self, track, publication, participant):
        if (participant.identity == self.client_identity
                and publication.source == rtc.TrackSource.SOURCE_MICROPHONE
                and isinstance(track, rtc.RemoteAudioTrack)):
            if self.microphone is not None and track.sid != self.microphone.sid:
                self.end_call("microphone_replaced")
            self.microphone = track
            self.microphone_ready.set()

    def on_track_unsubscribed(self, track, _publication, participant):
        if participant.identity == self.client_identity and self.microphone and self.microphone.sid == track.sid:
            self.clear_microphone("microphone_unsubscribed")

    def on_participant_disconnected(self, participant):
        if participant.identity == self.client_identity:
            self.clear_microphone("client_disconnected")

    def on_quality_changed(self, participant, quality):
        if (participant and participant.identity == self.client_identity
                and quality == rtc.ConnectionQuality.QUALITY_LOST):
            self.abort_session("client_connection_lost")

    def clear_microphone(self, reason):
        self.microphone = None
        self.microphone_ready.clear()
        self.abort_session(reason)

    def abort_session(self, reason):
        while not self.controls.empty():
            self.controls.get_nowait()
        self.end_call(reason)

    def on_data(self, packet):
        if (packet.topic != CONTROL_TOPIC or packet.participant is None
                or packet.participant.identity != self.client_identity or len(packet.data) > 256):
            return
        try:
            command = json.loads(packet.data)
        except (UnicodeError, ValueError):
            return
        if isinstance(command, dict):
            action = command.get("action")
            if action in ("start", "stop", "mute", "status") and not self.controls.full():
                LOG.info("LiveKit client requested %s", action)
                self.controls.put_nowait(command)

    def end_call(self, reason):
        if self.call and not self.call.done() and not self.call.cancelling():
            self.abort_reason = reason
            self.call.cancel()

    async def status(self, state, code=None):
        self.state = state
        self.state_code = code
        payload = {"state": state}
        if code:
            payload["code"] = code
        try:
            await asyncio.wait_for(self.room.local_participant.publish_data(
                json.dumps(payload), reliable=True, topic=STATE_TOPIC,
                destination_identities=[self.client_identity],
            ), 2)
        except (PublishDataError, TimeoutError):
            LOG.debug("Status delivery failed for %s", state)

    async def run_controls(self):
        while True:
            command = await self.controls.get()
            action = command.get("action")
            if action == "start":
                if self.call is None or self.call.done():
                    self.abort_reason = None
                    self.muted = False
                    self.call = asyncio.create_task(self.run_call())
                else:
                    await self.status(self.state, self.state_code)
            elif action == "stop":
                self.end_call("client_stop")
                if self.call is not None and not self.call.done():
                    await asyncio.gather(self.call, return_exceptions=True)
                if self.state != "idle" or self.call is None or self.call.cancelled():
                    await self.status("idle")
            elif action == "status":
                await self.status(self.state, self.state_code)
            elif action == "mute" and isinstance(command.get("muted"), bool):
                self.muted = command["muted"]
                if self.socket is not None:
                    with contextlib.suppress(WebSocketException):
                        await dotdot_message(self.socket, "mute", muted=self.muted)

    async def send_mic(self, socket, track, stats):
        stream = rtc.AudioStream.from_track(
            track=track, sample_rate=16000, num_channels=1, frame_size_ms=20, capacity=5,
        )
        pending = bytearray()
        try:
            while True:
                try:
                    async with asyncio.timeout(MIC_TIMEOUT):
                        event = await anext(stream)
                except StopAsyncIteration:
                    raise CallError("microphone_ended") from None
                except TimeoutError:
                    if self.muted or track.muted:
                        continue
                    raise CallError("microphone_timeout") from None
                if self.muted:
                    pending.clear()
                    continue
                pending.extend(event.frame.data.cast("B"))
                while len(pending) >= SAMPLES * 2:
                    pcm = bytes(pending[:SAMPLES * 2])
                    del pending[:SAMPLES * 2]
                    header = struct.pack(">BI", 1, stats["uplink"] & 0xFFFFFFFF)
                    await socket.send(header + pcm)
                    stats["uplink"] += 1
                    if any(abs(sample) > 500 for (sample,) in struct.iter_unpack("<h", pcm)):
                        stats["uplink_signal"] += 1
        finally:
            await stream.aclose()

    async def receive_dotdot(self, socket, microphone, stats):
        mic_task = None
        recv_task = None
        start_by = asyncio.get_running_loop().time() + 55
        try:
            while True:
                timeout = max(0, start_by - asyncio.get_running_loop().time()) if mic_task is None else None
                if mic_task is None:
                    message = await asyncio.wait_for(socket.recv(), timeout)
                else:
                    recv_task = asyncio.create_task(socket.recv())
                    await asyncio.wait((recv_task, mic_task), return_when=asyncio.FIRST_COMPLETED)
                    if mic_task.done():
                        mic_task.result()
                        raise CallError("microphone_ended")
                    message = recv_task.result()
                if isinstance(message, str):
                    event = json.loads(message)
                    if event.get("type") == "error":
                        raise CallError(event.get("code", "dotdot_error"))
                    if event.get("type") == "state":
                        state = event.get("state")
                        if state == "idle":
                            return
                        if state in ("listening", "speaking"):
                            if mic_task is None:
                                mic_task = asyncio.create_task(self.send_mic(socket, microphone, stats))
                            await self.status(state)
                    continue
                if len(message) != SAMPLES * 2 + 5 or message[0] != 2:
                    raise CallError("dotdot_invalid_audio_frame")
                if mic_task is None:
                    mic_task = asyncio.create_task(self.send_mic(socket, microphone, stats))
                    await self.status("listening")
                audio = rtc.AudioFrame(message[5:], 16000, 1, SAMPLES)
                await asyncio.wait_for(self.audio_out.capture_frame(audio), 2)
                stats["downlink"] += 1
        finally:
            tasks = [task for task in (mic_task, recv_task) if task is not None]
            for task in tasks:
                task.cancel()
            await asyncio.gather(*tasks, return_exceptions=True)

    async def run_call(self):
        stats = dict(uplink=0, uplink_signal=0, downlink=0)
        error = None
        try:
            await self.status("connecting")
            try:
                await asyncio.wait_for(self.microphone_ready.wait(), 8)
            except TimeoutError:
                raise CallError("microphone_unavailable") from None
            async with connect(
                self.dotdot_url, additional_headers={"Authorization": f"Bearer {self.dotdot_token}"},
                compression=None, open_timeout=5, close_timeout=2, max_size=8192, max_queue=8, proxy=None,
            ) as socket:
                await dotdot_message(socket, "hello", protocol_version=1, device_id="livekit-bridge",
                                     muted=self.muted, audio_format=PCM_FORMAT)
                welcome = json.loads(await asyncio.wait_for(socket.recv(), 5))
                if (welcome.get("type") != "welcome" or welcome.get("protocol_version") != 1
                        or welcome.get("audio_format") != PCM_FORMAT):
                    raise CallError("dotdot_incompatible_protocol")
                if welcome.get("session_state") != "idle":
                    raise CallError("dotdot_busy")
                self.socket = socket
                try:
                    await dotdot_message(socket, "trigger", action="start", source="button")
                    await self.receive_dotdot(socket, self.microphone, stats)
                finally:
                    self.socket = None
                    with contextlib.suppress(WebSocketException, TimeoutError):
                        await asyncio.wait_for(dotdot_message(socket, "trigger", action="stop", source="button"), 2)
        except asyncio.CancelledError:
            pass
        except CallError as exc:
            error = str(exc)
        except TimeoutError:
            error = "bridge_timeout"
        except (WebSocketException, OSError, ValueError):
            error = "dotdot_connection_failed"
        except Exception:
            LOG.exception("Unexpected audio bridge failure")
            error = "bridge_error"
        finally:
            self.socket = None
            self.audio_out.clear_queue()
            await self.status("error" if error else "idle", error or self.abort_reason)
            LOG.info("Call finished: reason=%s uplink_frames=%d uplink_signal_frames=%d downlink_frames=%d",
                     error or self.abort_reason or "dotdot_ended", stats["uplink"], stats["uplink_signal"], stats["downlink"])


async def serve(room_name, client_identity, bridge_identity):
    room = rtc.Room()
    audio_out = rtc.AudioSource(16000, 1, queue_size_ms=80)
    bridge = Bridge(room, audio_out, client_identity, os.environ.get("DOTDOT_URL", "ws://127.0.0.1:8765/ws"),
                    os.environ["DOTDOT_TOKEN"])
    stopped = asyncio.Event()
    if os.name != "nt":
        for sig in (signal.SIGTERM, signal.SIGINT):
            asyncio.get_running_loop().add_signal_handler(sig, stopped.set)
    workers = []
    try:
        await asyncio.wait_for(room.connect(
            os.environ["LIVEKIT_URL"], room_token(room_name, bridge_identity, bridge=True),
            rtc.RoomOptions(single_peer_connection=False),
        ), 25)
        room.local_participant.set_track_subscription_permissions(
            allow_all_participants=False,
            participant_permissions=[rtc.ParticipantTrackPermission(participant_identity=client_identity, allow_all=True)],
        )
        output = rtc.LocalAudioTrack.create_audio_track(OUTPUT_TRACK, audio_out)
        await room.local_participant.publish_track(output, rtc.TrackPublishOptions(source=rtc.TrackSource.SOURCE_MICROPHONE))
        LOG.info("Joined LiveKit room %s as %s and published %s", room_name, bridge_identity, OUTPUT_TRACK)
        workers = [asyncio.create_task(work) for work in (stopped.wait(), bridge.finished.wait(), bridge.run_controls())]
        done, _ = await asyncio.wait(workers, return_when=asyncio.FIRST_COMPLETED)
        for worker in done:
            worker.result()
        if not stopped.is_set():
            raise RuntimeError("LiveKit room disconnected")
    finally:
        for worker in workers:
            worker.cancel()
        await asyncio.gather(*workers, return_exceptions=True)
        bridge.end_call("service_stopping")
        if bridge.call is not None:
            await asyncio.gather(bridge.call, return_exceptions=True)
        try:
            await room.disconnect()
        finally:
            await audio_out.aclose()


def main():
    parser = argparse.ArgumentParser(description="Connect Dotdot audio to a LiveKit room.")
    parser.add_argument("command", choices=("serve", "client-token"))
    parser.add_argument("--days", type=int, help="Client token lifetime in days (1-365)")
    args = parser.parse_args()
    if args.days is not None and (args.command != "client-token" or not 1 <= args.days <= 365):
        parser.error("--days requires client-token and a value from 1 to 365")
    room_name = os.environ.get("LIVEKIT_ROOM", "dot-voice")
    client_identity = os.environ.get("LIVEKIT_CLIENT_IDENTITY", "dot-client")
    bridge_identity = os.environ.get("LIVEKIT_BRIDGE_IDENTITY", "dot-bridge")
    if client_identity == bridge_identity:
        parser.error("The client and bridge must have distinct identities")
    required = ["LIVEKIT_API_KEY", "LIVEKIT_API_SECRET"]
    if args.command == "serve":
        required += ["LIVEKIT_URL", "DOTDOT_TOKEN"]
    missing = [name for name in required if not os.environ.get(name, "").strip()]
    if missing:
        parser.error(f"Set the following environment variables: {', '.join(missing)}")
    if args.command == "client-token":
        print(room_token(room_name, client_identity, client_days=args.days))
    else:
        logging.basicConfig(level=logging.INFO, format="%(levelname)s %(name)s: %(message)s")
        asyncio.run(serve(room_name, client_identity, bridge_identity))


if __name__ == "__main__":
    main()
