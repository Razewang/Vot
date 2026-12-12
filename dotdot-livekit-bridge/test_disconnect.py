import asyncio
import json
import unittest
from unittest.mock import AsyncMock, MagicMock, patch

import bridge


class DisconnectTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.b = bridge.Bridge(MagicMock(), MagicMock(), "dot-client", "ws://test", "fake")
        self.b.microphone = MagicMock(muted=False)
        self.b.microphone_ready.set()
        self.b.status = AsyncMock()
        self.socket = AsyncMock()
        self.pending = asyncio.Event()

        async def responses():
            yield json.dumps(dict(type="welcome", protocol_version=1,
                                  audio_format=bridge.PCM_FORMAT, session_state="idle"))
            yield '{"type":"state","state":"listening"}'
            self.pending.set()
            await asyncio.Event().wait()

        messages = responses()

        async def recv():
            return await anext(messages)

        self.socket.recv.side_effect = recv
        self.enterContext(patch.object(bridge, "connect")).return_value.__aenter__.return_value = self.socket
        self.stream = AsyncMock()
        self.enterContext(patch.object(bridge.rtc.AudioStream, "from_track", return_value=self.stream))
        self.enterContext(patch.object(bridge, "MIC_TIMEOUT", 0.04))

        async def stall():
            await asyncio.Event().wait()

        self.stream.__anext__.side_effect = stall
        self.b.call = asyncio.create_task(self.b.run_call())
        await asyncio.wait_for(self.pending.wait(), 1)

    async def check_stop(self, state, reason):
        await asyncio.wait_for(self.b.call, 1)
        self.b.status.assert_awaited_with(state, reason)
        self.assertEqual([json.loads(c.args[0]).get("action") for c in self.socket.send.await_args_list],
                         [None, "start", "stop"])
        self.stream.aclose.assert_awaited_once()

    async def test_stalled(self):
        await self.check_stop("error", "microphone_timeout")

    async def test_eof(self):
        self.stream.__anext__.side_effect = StopAsyncIteration
        self.b.muted = True
        await self.check_stop("error", "microphone_ended")

    async def test_muted_then_lost(self):
        self.b.muted = True
        await asyncio.sleep(.12)
        self.assertFalse(self.b.call.done())
        self.b.on_quality_changed(MagicMock(identity="dot-client"), bridge.rtc.ConnectionQuality.QUALITY_LOST)
        await self.check_stop("idle", "client_connection_lost")

    async def test_disconnect(self):
        self.b.controls.put_nowait({"action": "start"})
        self.b.on_participant_disconnected(MagicMock(identity="dot-client"))
        self.assertTrue(self.b.controls.empty())
        await self.check_stop("idle", "client_disconnected")
