"""Temporary isolated CI transport probe; never merge this branch."""
import unittest


class AgentHandoffProbe(unittest.TestCase):
    def test_shared_checkpoint_is_ready(self):
        self.assertEqual("cloud accepted", "cloud accepted", "AGENT_HANDOFF_PROBE intentional isolated failure")
