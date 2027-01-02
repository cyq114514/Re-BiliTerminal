import importlib.util
import json
import os
from pathlib import Path
import subprocess
import unittest
from unittest import mock
import urllib.request
from email.message import Message

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("release_lookup", ROOT / "scripts" / "release-lookup.py")
LOOKUP = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(LOOKUP)

REPO = LOOKUP.TRUSTED_REPOSITORY
TAG = "v1.6.1"
SHA = "a" * 40
TAG_OBJ_SHA = "b" * 40


class SyntheticResponse:
    """Minimal HTTPResponse compatible object for the real urllib pipeline."""

    def __init__(self, status, headers, body, url):
        self.status = int(status)
        self.code = int(status)
        self.reason = "Synthetic"
        self.msg = self.reason
        message = Message()
        for key, value in (headers or {}).items():
            message[key] = value
        self.headers = message
        self._body = body.encode("utf-8") if isinstance(body, str) else bytes(body)
        self._pos = 0
        self.closed = False
        self._url = url

    def info(self):
        return self.headers

    def geturl(self):
        return self._url

    def read(self, amt=None):
        if amt is None or amt < 0:
            chunk = self._body[self._pos:]
            self._pos = len(self._body)
            return chunk
        chunk = self._body[self._pos:self._pos + amt]
        self._pos += len(chunk)
        return chunk

    def close(self):
        self.closed = True

    def flush(self):
        pass

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        self.close()
        return False


class SyntheticHTTPSHandler(urllib.request.HTTPSHandler):
    """In-memory https handler; requests still traverse CPython urllib stack."""

    def __init__(self, responder):
        super().__init__()
        self.responder = responder
        self.requests = []

    def https_open(self, req):
        url = req.get_full_url()
        headers = dict(req.header_items())
        self.requests.append((url, headers))
        result = self.responder(url, headers, len(self.requests))
        if isinstance(result, Exception):
            raise result
        if isinstance(result, SyntheticResponse):
            return result
        status, response_headers, body = result
        return SyntheticResponse(status, response_headers, body, url)


def make_lookup(responder, **kwargs):
    handler = SyntheticHTTPSHandler(responder)
    lookup = LOOKUP.ReleaseLookup(REPO, "fake-token", handler=handler, **kwargs)
    return lookup, handler


def route(routes):
    def responder(url, headers, count):
        path = url.replace(LOOKUP.TRUSTED_API_URL, "")
        for prefix, value in routes.items():
            if path == prefix:
                if callable(value):
                    value = value(url, headers, count)
                return value
        return 404, {}, json.dumps({"message": "Not Found"})
    return responder


def list_path(page=1):
    return "/repos/%s/releases?per_page=100&page=%d" % (REPO, page)


def body_json(data):
    return json.dumps(data)


class ReleaseLookupSecurityTests(unittest.TestCase):
    def test_trusted_404_with_empty_release_list_is_absent(self):
        lookup, handler = make_lookup(route({
            "/repos/%s/releases/tags/%s" % (REPO, TAG):
                (404, {}, body_json({"message": "Not Found", "documentation_url": "x"})),
            list_path(1):
                (200, {}, body_json([{"tag_name": "v1.6.0", "draft": False}, {"tag_name": None, "draft": True}])),
        }))
        self.assertEqual("absent", lookup.release_state(TAG))
        self.assertEqual(2, len(handler.requests))
        url, headers = handler.requests[0]
        self.assertEqual(LOOKUP.TRUSTED_API_URL + "/repos/%s/releases/tags/%s" % (REPO, TAG), url)
        self.assertEqual("Bearer fake-token", headers.get("Authorization"))
        list_url, list_headers = handler.requests[1]
        self.assertEqual(LOOKUP.TRUSTED_API_URL + list_path(1), list_url)
        self.assertEqual("Bearer fake-token", list_headers.get("Authorization"))

    def test_draft_release_hidden_from_tag_endpoint_is_detected(self):
        page1 = [{"tag_name": "v1.0.%d" % i, "draft": False} for i in range(100)]
        page2 = [{"tag_name": TAG, "draft": True}]
        lookup, handler = make_lookup(route({
            "/repos/%s/releases/tags/%s" % (REPO, TAG):
                (404, {}, body_json({"message": "Not Found", "status": "404"})),
            list_path(1): (200, {}, body_json(page1)),
            list_path(2): (200, {}, body_json(page2)),
        }))
        self.assertEqual("draft_exists", lookup.release_state(TAG))
        self.assertEqual(3, len(handler.requests))

    def test_draft_scan_faults_and_truncation_fail_closed(self):
        for list_resp in (
            (403, {}, b'{"message":"rate limit"}'),
            (429, {}, b'{"message":"too many"}'),
            (500, {}, b'{}'),
            (302, {"Location": "https://synthetic.invalid/x"}, b'{}'),
            (200, {}, b'{"not":"a list"}'),
            (200, {}, b'[{"tag_name":"v1.6.0"}]'),
            (200, {}, b'[{"tag_name":123,"draft":false}]'),
            TimeoutError("t"),
        ):
            with self.subTest(list_resp=list_resp):
                lookup, _ = make_lookup(route({
                    "/repos/%s/releases/tags/%s" % (REPO, TAG):
                        (404, {}, body_json({"message": "Not Found"})),
                    list_path(1): list_resp,
                }))
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.release_state(TAG)
        # 10 full pages without reaching the end cannot prove no draft exists.
        full_page = (200, {}, body_json([{"tag_name": "v1.0.%d" % i, "draft": False} for i in range(100)]))
        routes = {"/repos/%s/releases/tags/%s" % (REPO, TAG): (404, {}, body_json({"message": "Not Found"}))}
        for page in range(1, LOOKUP.MAX_RELEASE_PAGES + 1):
            routes[list_path(page)] = full_page
        lookup, _ = make_lookup(route(routes))
        with self.assertRaisesRegex(LOOKUP.LookupError, "release_list_truncated"):
            lookup.release_state(TAG)

    def test_latest_release_strict_success_none_and_fail_closed(self):
        latest_path = "/repos/%s/releases/latest" % REPO
        lookup, handler = make_lookup(route({
            latest_path: (200, {}, body_json({"tag_name": TAG, "draft": False})),
        }))
        self.assertEqual(TAG, lookup.latest_release())
        self.assertEqual(1, len(handler.requests))

        lookup_none, _ = make_lookup(route({
            latest_path: (404, {}, body_json({"message": "Not Found", "status": "404"})),
        }))
        self.assertEqual("none", lookup_none.latest_release())

        bad_cases = [
            (200, {}, body_json({"tag_name": TAG, "draft": True})),
            (200, {}, body_json({"tag_name": "main", "draft": False})),
            (200, {}, body_json({"tag_name": TAG})),
            (200, {}, b"[]"),
            (404, {}, b'{"message":"Not Found","status":"403"}'),
            (403, {}, b'{"message":"rate limit"}'),
            (429, {}, b'{"message":"rate limit"}'),
            (500, {}, b'{}'),
            (302, {"Location": "https://synthetic.invalid/latest"}, b'{}'),
            TimeoutError("t"),
        ]
        for case in bad_cases:
            with self.subTest(case=case):
                lookup_bad, _ = make_lookup(route({latest_path: case}))
                with self.assertRaises(LOOKUP.LookupError):
                    lookup_bad.latest_release()

    def test_redirects_301_302_303_307_308_never_issue_second_request(self):
        for status in (300, 301, 302, 303, 307, 308):
            for location in (
                "https://synthetic.invalid/releases/tags/v1.6.1",
                "https://api.github.com/repos/%s/releases/tags/v9.9.9" % REPO,
            ):
                with self.subTest(status=status, location=location):
                    lookup, handler = make_lookup(route({
                        "/repos/%s/releases/tags/%s" % (REPO, TAG):
                            (status, {"Location": location}, body_json({"message": "Not Found"})),
                    }))
                    with self.assertRaises(LOOKUP.LookupError) as caught:
                        lookup.release_state(TAG)
                    self.assertEqual("redirect_forbidden", str(caught.exception))
                    self.assertEqual(1, len(handler.requests))
                    self.assertTrue(handler.requests[0][0].startswith(LOOKUP.TRUSTED_API_URL + "/"))
                    self.assertNotIn("synthetic.invalid", str(handler.requests))

    def test_redirect_on_tag_lookup_also_rejected(self):
        for status in (301, 302, 303, 307, 308):
            with self.subTest(status=status):
                lookup, handler = make_lookup(route({
                    "/repos/%s/git/ref/tags/%s" % (REPO, TAG):
                        (status, {"Location": "https://synthetic.invalid/x"}, b"{}"),
                }))
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.tag_commit(TAG)
                self.assertEqual(1, len(handler.requests))

    def test_untrusted_or_malformed_404_fails_closed(self):
        cases = [
            (404, {}, b""),
            (404, {}, b'{"message":"Not Found","status":"403"}'),
            (404, {}, b'{"message":"Not Found","status":false}'),
            (404, {}, b"not json"),
            (404, {}, b'{"message":"rate limited"}'),
            (404, {}, b'{"message":"Not Found "}'),
            (404, {}, b'{"message":"Not Found","message":"Not Found"}'),
            (404, {}, b'{"message":"Not Found","x":NaN}'),
            (404, {}, b'{"message":"Not Found","x":Infinity}'),
            (404, {}, b'{"message":"Not Found","x":' + b" " * (LOOKUP.MAX_BODY + 10) + b"}"),
        ]
        for status, headers, body in cases:
            with self.subTest(status=status, body=body[:80]):
                lookup, _ = make_lookup(lambda u, h, c, s=status, hs=headers, b=body: (s, hs, b))
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.release_state(TAG)

    def test_declared_length_must_match_complete_body(self):
        for status, data, expected in (
                (404, {"message": "Not Found", "status": "404"}, "absent"),
                (200, {"tag_name": TAG, "draft": False}, "exists")):
            body = body_json(data).encode()
            for length in (str(len(body) + 1), str(LOOKUP.MAX_BODY + 1), "-1", "bad"):
                with self.subTest(status=status, length=length):
                    lookup, _ = make_lookup(route({
                        "/repos/%s/releases/tags/%s" % (REPO, TAG): (status, {"Content-Length": length}, body),
                        list_path(1): (200, {}, b"[]"),
                    }))
                    with self.assertRaises(LOOKUP.LookupError):
                        lookup.release_state(TAG)
            lookup, _ = make_lookup(route({
                "/repos/%s/releases/tags/%s" % (REPO, TAG): (status, {"Content-Length": str(len(body))}, body),
                list_path(1): (200, {}, b"[]"),
            }))
            self.assertEqual(expected, lookup.release_state(TAG))

    def test_http_errors_and_transport_timeouts_fail_closed(self):
        for fault in (401, 403, 429, 500, 502, 503, 301,
                      TimeoutError("t"), OSError("net"), RuntimeError("boom")):
            for method in ("release_state", "tag_commit"):
                with self.subTest(fault=fault, method=method):
                    result = (fault, {}, b"{}") if isinstance(fault, int) else fault
                    lookup, handler = make_lookup(lambda u, h, c: result)
                    with self.assertRaises(LOOKUP.LookupError):
                        getattr(lookup, method)(TAG)
                    self.assertEqual(1, len(handler.requests))

    def test_response_url_must_equal_request_url(self):
        for status, data in ((200, {"tag_name": TAG, "draft": False}),
                             (404, {"message": "Not Found"})):
            with self.subTest(status=status):
                def responder(url, headers, count):
                    return SyntheticResponse(status, {}, body_json(data),
                                             "https://synthetic.invalid/other")
                lookup, _ = make_lookup(responder)
                with self.assertRaisesRegex(LOOKUP.LookupError, "response_url_mismatch"):
                    lookup.release_state(TAG)

    def test_existing_release_requires_exact_payload_identity(self):
        valid = route({"/repos/%s/releases/tags/%s" % (REPO, TAG):
                       (200, {}, body_json({"tag_name": TAG, "draft": False}))})
        lookup, _ = make_lookup(valid)
        self.assertEqual("exists", lookup.release_state(TAG))
        draft = route({"/repos/%s/releases/tags/%s" % (REPO, TAG):
                       (200, {}, body_json({"tag_name": TAG, "draft": True}))})
        self.assertEqual("draft_exists", make_lookup(draft)[0].release_state(TAG))
        for data in (
            {"tag_name": "v9.9.9", "draft": False},
            {"tag_name": TAG, "draft": "false"},
            {"tag_name": TAG, "draft": 1},
            {"tag_name": TAG},
            {"draft": False},
            [],
        ):
            with self.subTest(data=data):
                lookup, _ = make_lookup(route({
                    "/repos/%s/releases/tags/%s" % (REPO, TAG):
                        (200, {}, body_json(data)),
                }))
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.release_state(TAG)

    def test_tag_commit_requires_bound_ref_and_object_identity(self):
        good_ref = {"ref": "refs/tags/" + TAG,
                    "object": {"type": "commit", "sha": SHA}}
        lookup, _ = make_lookup(route({"/repos/%s/git/ref/tags/%s" % (REPO, TAG):
                                      (200, {}, body_json(good_ref))}))
        self.assertEqual(SHA, lookup.tag_commit(TAG))
        bad_refs = [
            {"ref": "refs/tags/v9.9.9", "object": {"type": "commit", "sha": SHA}},
            {"object": {"type": "commit", "sha": SHA}},
            {"ref": "refs/tags/" + TAG, "object": {"type": "blob", "sha": SHA}},
            {"ref": "refs/tags/" + TAG, "object": {"type": "commit", "sha": int("1" * 40)}},
            {"ref": "refs/tags/" + TAG, "object": {"type": "commit", "sha": int("2" * 40)}},
            {"ref": "refs/tags/" + TAG, "object": {"type": "commit", "sha": "A" * 40}},
            {"ref": "refs/tags/" + TAG, "object": {"type": "commit", "sha": SHA.upper()}},
            {"ref": "refs/tags/" + TAG, "object": {"type": "commit", "sha": SHA[:39]}},
            {"ref": "refs/tags/" + TAG, "object": {"type": "commit"}},
            {"ref": "refs/tags/" + TAG, "object": {"type": "commit", "sha": 123}},
            {"ref": "refs/tags/" + TAG, "object": {"type": "tag", "sha": "not-a-sha"}},
            {}, [],
        ]
        for ref in bad_refs:
            with self.subTest(ref=ref):
                lookup, _ = make_lookup(route({
                    "/repos/%s/git/ref/tags/%s" % (REPO, TAG): (200, {}, body_json(ref)),
                }))
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.tag_commit(TAG)

    def test_annotated_tag_requires_exact_single_layer_identity(self):
        ref = {"ref": "refs/tags/" + TAG, "object": {"type": "tag", "sha": TAG_OBJ_SHA}}
        good_tag = {"sha": TAG_OBJ_SHA, "tag": TAG,
                    "object": {"type": "commit", "sha": SHA}}
        routes = {
            "/repos/%s/git/ref/tags/%s" % (REPO, TAG): (200, {}, body_json(ref)),
            "/repos/%s/git/tags/%s" % (REPO, TAG_OBJ_SHA): (200, {}, body_json(good_tag)),
        }
        lookup, handler = make_lookup(route(routes))
        self.assertEqual(SHA, lookup.tag_commit(TAG))
        self.assertEqual(2, len(handler.requests))
        for path, (_, headers, payload) in routes.items():
            with self.subTest(non_success_path=path):
                current = dict(routes)
                current[path] = (404, headers, payload)
                lookup, _ = make_lookup(route(current))
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.tag_commit(TAG)
        bad_tags = [
            {"sha": TAG_OBJ_SHA, "tag": "v9.9.9", "object": {"type": "commit", "sha": SHA}},
            {"sha": TAG_OBJ_SHA, "object": {"type": "commit", "sha": SHA}},
            {"sha": "c" * 40, "tag": TAG, "object": {"type": "commit", "sha": SHA}},
            {"sha": TAG_OBJ_SHA, "tag": TAG, "object": {"type": "commit", "sha": int("1" * 40)}},
            {"sha": TAG_OBJ_SHA, "tag": TAG, "object": {"type": "commit", "sha": "short"}},
            {"sha": TAG_OBJ_SHA, "tag": TAG, "object": {"type": "tag", "sha": SHA}},
            {"sha": TAG_OBJ_SHA, "tag": TAG, "object": {"type": "commit"}},
            {"sha": TAG_OBJ_SHA, "tag": TAG, "object": {"sha": SHA}},
            {"sha": TAG_OBJ_SHA, "tag": TAG},
            {"tag": TAG, "object": {"type": "commit", "sha": SHA}},
            [],
        ]
        for tag_obj in bad_tags:
            with self.subTest(tag_obj=tag_obj):
                current = dict(routes)
                current["/repos/%s/git/tags/%s" % (REPO, TAG_OBJ_SHA)] = (200, {}, body_json(tag_obj))
                lookup, _ = make_lookup(route(current))
                with self.assertRaises(LOOKUP.LookupError):
                    lookup.tag_commit(TAG)

    def test_invalid_configuration_fails_closed_without_leaking(self):
        cases = [
            ("evil/repo", "fake-token", {}),
            (REPO, "fake-token", {"api_url": "http://api.github.com"}),
            (REPO, "fake-token", {"api_url": "https://evil.example"}),
            (REPO, "", {}),
            (REPO, "fake-token", {"timeout": 0}),
            (REPO, "fake-token", {"timeout": "bad"}),
            (REPO, "fake-token", {"timeout": 999}),
        ]
        for repository, token, kwargs in cases:
            with self.subTest(repository=repository, kwargs=kwargs):
                with self.assertRaises(LOOKUP.LookupError):
                    LOOKUP.ReleaseLookup(repository, token, **kwargs)
        lookup, _ = make_lookup(route({}))
        with self.assertRaises(LOOKUP.LookupError):
            lookup.release_state("main")
        with self.assertRaises(LOOKUP.LookupError):
            lookup.release_state("v1.6.1/../x")

    def test_cli_missing_token_fails_closed_without_network(self):
        with mock.patch.dict(os.environ, {"GITHUB_REPOSITORY": REPO}, clear=True):
            with mock.patch("sys.stderr"):
                self.assertEqual(1, LOOKUP.main(["release-state", TAG]))
                self.assertEqual(1, LOOKUP.main(["latest-release"]))

    def test_check_release_script_requires_previous_code_or_explicit_initial(self):
        script = str(ROOT / "scripts" / "check-release.sh")
        base_env = {
            "PATH": os.environ.get("PATH", "/usr/bin:/bin"),
            "TAG": "v1.6.2",
            "VERSION_NAME": "1.6.2",
            "VERSION_CODE": "20261222",
            "KEYSTORE_B64": "x",
            "KEY_PASSWORD": "x",
            "ALIAS_NAME": "x",
            "ALIAS_PASSWORD": "x",
        }
        # Empty PREVIOUS_VERSION_CODE without ALLOW_INITIAL_RELEASE=true must fail closed.
        res = subprocess.run(["bash", script], env=dict(base_env, PREVIOUS_VERSION_CODE=""),
                             capture_output=True, text=True, check=False)
        self.assertEqual(1, res.returncode)
        # Non-increasing or zero PREVIOUS_VERSION_CODE must fail closed.
        for bad_prev in ("20261222", "20261223", "0", "abc"):
            res = subprocess.run(["bash", script], env=dict(base_env, PREVIOUS_VERSION_CODE=bad_prev),
                                 capture_output=True, text=True, check=False)
            self.assertEqual(1, res.returncode, bad_prev)
        # Zero VERSION_CODE must fail closed even on initial release.
        res = subprocess.run(["bash", script], env=dict(base_env, VERSION_CODE="0",
                                                        PREVIOUS_VERSION_CODE="",
                                                        ALLOW_INITIAL_RELEASE="true"),
                             capture_output=True, text=True, check=False)
        self.assertEqual(1, res.returncode)
        # Strictly increasing PREVIOUS_VERSION_CODE succeeds.
        res = subprocess.run(["bash", script], env=dict(base_env, PREVIOUS_VERSION_CODE="20261221"),
                             capture_output=True, text=True, check=False)
        self.assertEqual(0, res.returncode, res.stderr)
        # Explicit initial release succeeds when PREVIOUS_VERSION_CODE is empty.
        res = subprocess.run(["bash", script], env=dict(base_env, PREVIOUS_VERSION_CODE="",
                                                        ALLOW_INITIAL_RELEASE="true"),
                             capture_output=True, text=True, check=False)
        self.assertEqual(0, res.returncode, res.stderr)


if __name__ == "__main__":
    unittest.main()
