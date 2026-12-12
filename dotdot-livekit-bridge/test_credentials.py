import base64
import json
import os
import secrets
import unittest
from unittest.mock import patch

import bridge


class CredentialsTest(unittest.TestCase):
    def test_client_grants_and_expiry(self):
        with patch.dict(os.environ, LIVEKIT_API_KEY="test-key", LIVEKIT_API_SECRET=secrets.token_hex(32)):
            encoded = bridge.room_token("dot-voice", "dot-client").split(".")[1]
        claims = json.loads(base64.urlsafe_b64decode(encoded + "=" * (-len(encoded) % 4)))
        self.assertEqual(claims["sub"], "dot-client")
        self.assertAlmostEqual(claims["exp"] - claims["nbf"], 600, delta=1)
        grants = claims["video"]
        self.assertTrue(grants["roomJoin"])
        self.assertEqual(grants["room"], "dot-voice")
        self.assertTrue(grants["canPublishData"])
        self.assertTrue(grants["canSubscribe"])
        self.assertEqual(grants["canPublishSources"], ["microphone"])
        self.assertFalse(grants.get("roomAdmin", False))

    def test_other_participants_cannot_start_a_call(self):
        from types import SimpleNamespace
        from unittest.mock import MagicMock

        worker = bridge.Bridge(MagicMock(), MagicMock(), "dot-client", "ws://localhost", "test")
        packet = SimpleNamespace(participant=SimpleNamespace(identity="unknown"),
                                 topic="dotdot.control", data=b'{"action":"start"}')
        worker.on_data(packet)
        self.assertTrue(worker.controls.empty())
        packet.participant.identity = "dot-client"
        worker.on_data(packet)
        self.assertEqual(worker.controls.get_nowait(), {"action": "start"})
