import importlib.util
import json
import os
from pathlib import Path
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("release_lookup", ROOT / "scripts" / "release-lookup.py")
LOOKUP = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(LOOKUP)

REPO = LOOKUP.TRUSTED_REPOSITORY
TAG = "v1.6.1"
SHA = "a" * 40


def transport(status, body):
    if isinstance(body, (dict, list)):
        body = json.dumps(body).encode("utf-8")
    elif isinstance(body, str):
        body = body.encode("utf-8")
    return lambda url, headers: (status, body)


class ReleaseLookupTests(unittest.TestCase):
    def make(self, status=200, body=b"{}", **kwargs):
        options = {"token": "fake-token", "transport": transport(status, body)}
        options.update(kwargs)
        return LOOKUP.ReleaseLookup(options.pop("repository", REPO), **options)

    def test_trusted_404_is_absent(self):
        lookup = self.make(404, {"message": "Not Found", "documentation_url": "x"})
        self.assertEqual("absent", lookup.release_state(TAG))

    def test_untrusted_or_malformed_404_fails_closed(self):
        for body in (b"", b"not json", {"message": "rate limited"},
                     {"message": "Not Found ", "extra": 1}):
            with self.subTest(body=body):
                lookup = self.make(404, body)
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.release_state(TAG)

    def test_http_403_429_and_5xx_fail_closed(self):
        for status in (403, 429, 500, 502, 503, 301):
            with self.subTest(status=status):
                lookup = self.make(status, {"message": "blocked"})
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.release_state(TAG)
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.tag_commit(TAG)

    def test_timeout_and_transport_errors_fail_closed(self):
        for error in (TimeoutError("timeout"), OSError("network"), RuntimeError("boom")):
            with self.subTest(error=type(error).__name__):
                lookup = LOOKUP.ReleaseLookup(REPO, "fake-token",
                                              transport=lambda u, h, e=error: (_ for _ in ()).throw(e))
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.release_state(TAG)
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.tag_commit(TAG)

    def test_existing_release_is_exists_only_for_matching_payload(self):
        lookup = self.make(200, {"tag_name": TAG, "draft": False})
        self.assertEqual("exists", lookup.release_state(TAG))
        lookup = self.make(200, {"tag_name": TAG, "draft": True})
        self.assertEqual("exists", lookup.release_state(TAG))
        for body in ({"tag_name": "v9.9.9", "draft": False},
                     {"tag_name": TAG, "draft": "false"},
                     {"tag_name": TAG}, {}, []):
            with self.subTest(body=body):
                lookup = self.make(200, body)
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.release_state(TAG)

    def test_tag_commit_lightweight_annotated_and_invalid(self):
        ref = self.make(200, {"object": {"type": "commit", "sha": SHA}})
        self.assertEqual(SHA, ref.tag_commit(TAG))
        annotated_transport = {
            "/repos/%s/git/ref/tags/%s" % (REPO, TAG): {"object": {"type": "tag", "sha": "b" * 40}},
            "/repos/%s/git/tags/%s" % (REPO, "b" * 40): {"object": {"type": "commit", "sha": SHA}},
        }
        fake = LOOKUP.ReleaseLookup(REPO, "fake-token",
                                    transport=lambda url, headers: (200, json.dumps(
                                        annotated_transport[url.replace(LOOKUP.TRUSTED_API_URL, "")]).encode()))
        self.assertEqual(SHA, fake.tag_commit(TAG))
        bad_cases = [
            {"object": {"type": "blob", "sha": SHA}},
            {"object": {"type": "commit", "sha": "short"}},
            {},
            {"object": {"type": "tag", "sha": "b" * 40}},
        ]
        for body in bad_cases:
            with self.subTest(body=body):
                lookup = self.make(200, body)
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.tag_commit(TAG)

    def test_invalid_configuration_fails_closed(self):
        cases = [
            (("evil/repo", "fake-token"), {}),
            ((REPO, "fake-token"), {"api_url": "http://api.github.com"}),
            ((REPO, "fake-token"), {"api_url": "https://evil.example"}),
            ((REPO, ""), {}),
            ((REPO, "fake-token"), {"timeout": 0}),
            ((REPO, "fake-token"), {"timeout": "bad"}),
            ((REPO, "fake-token"), {"timeout": 999}),
        ]
        for args, kwargs in cases:
            with self.subTest(args=args, kwargs=kwargs):
                with self.assertRaises(LOOKUP.LookupError):
                    LOOKUP.ReleaseLookup(*args, **kwargs)
        lookup = self.make(200, {"tag_name": TAG, "draft": False})
        with self.assertRaises(LOOKUP.LookupError):
            lookup.release_state("main")
        with self.assertRaises(LOOKUP.LookupError):
            lookup.release_state("v1.6.1/../x")

    def test_cli_missing_token_fails_closed_without_network(self):
        with mock.patch.dict(os.environ, {"GITHUB_REPOSITORY": REPO}, clear=True):
            self.assertEqual(1, LOOKUP.main(["release-state", TAG]))


if __name__ == "__main__":
    unittest.main()
