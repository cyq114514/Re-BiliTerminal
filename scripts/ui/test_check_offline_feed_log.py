import unittest
from check_offline_feed_log import audit


class OfflineFeedLogTest(unittest.TestCase):
    def test_actual_markers_and_native_pseudoprotocol(self):
        result = audit(["RB_OFFLINE_PROOF_BEGIN", 'ijkmp_set_data_source(url="ijkmediadatasource:42")',
                        "RB_OFFLINE_PROOF_END"])
        self.assertEqual(result["result"], "PASS")
        self.assertEqual(result["native_source_log_records"], 1)

    def test_private_path_and_basename_fail_without_echo(self):
        for leak in ["native /data/local/offline-feed-private-path-fixture/episode/video.mp4",
                     'ijkmp_set_data_source(url="video.mp4")']:
            result = audit(["RB_OFFLINE_PROOF_BEGIN", leak, "RB_OFFLINE_PROOF_END"])
            self.assertEqual(result["result"], "FAIL")

    def test_reject_incomplete_or_ambiguous_live_window(self):
        for logs in [[], ["RB_OFFLINE_PROOF_BEGIN"], ["RB_OFFLINE_PROOF_END", "RB_OFFLINE_PROOF_BEGIN"],
                     ["RB_OFFLINE_PROOF_BEGIN", "RB_OFFLINE_PROOF_BEGIN", "RB_OFFLINE_PROOF_END"]]:
            with self.subTest(logs=logs), self.assertRaises(ValueError):
                audit(logs)


if __name__ == "__main__":
    unittest.main()
