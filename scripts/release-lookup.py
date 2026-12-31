#!/usr/bin/env python3
"""Strict read-only GitHub Release/tag lookup for ci.yml.

Only prints ``absent``/``exists``/an exact 40-hex commit SHA. Never prints
response bodies or tokens. Anything other than a trusted HTTP 200/404 response
(including 403/429/5xx, malformed 404 bodies, network errors and timeouts)
fails closed.
"""
import json
import os
import re
import socket
import sys
import urllib.error
import urllib.parse
import urllib.request

TRUSTED_REPOSITORY = "cyq114514/Re-BiliTerminal"
TRUSTED_API_URL = "https://api.github.com"
TAG_RE = re.compile(r"v[0-9]+\.[0-9]+\.[0-9]+(?:-?fix[0-9]*)?\Z")
SHA_RE = re.compile(r"[0-9a-f]{40}\Z")
MAX_BODY = 65536


class LookupError(Exception):
    pass


def _fail(code):
    raise LookupError(code)


class ReleaseLookup:
    def __init__(self, repository, token, api_url=TRUSTED_API_URL, timeout=20.0, transport=None):
        if repository != TRUSTED_REPOSITORY:
            _fail("untrusted_repository")
        if api_url != TRUSTED_API_URL:
            _fail("untrusted_api_url")
        if not token:
            _fail("missing_token")
        try:
            self.timeout = float(timeout)
        except (TypeError, ValueError):
            _fail("invalid_timeout")
        if not 0 < self.timeout <= 60:
            _fail("invalid_timeout")
        self.repository = repository
        self.token = token
        self.api_url = api_url
        self._transport = transport or self._http

    def _http(self, url, headers):
        request = urllib.request.Request(url, headers=headers, method="GET")
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                return response.status, response.read(MAX_BODY + 1)
        except urllib.error.HTTPError as exc:
            try:
                body = exc.read(MAX_BODY + 1)
            except Exception:
                body = b""
            return exc.code, body
        except (TimeoutError, socket.timeout):
            _fail("timeout")
        except urllib.error.URLError as exc:
            if isinstance(getattr(exc, "reason", None), (TimeoutError, socket.timeout)):
                _fail("timeout")
            _fail("transport_error")
        except Exception:
            _fail("transport_error")
        raise AssertionError("unreachable")

    def _get(self, path, allowed=(200,)):
        headers = {
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
            "Authorization": "Bearer " + self.token,
        }
        try:
            status, body = self._transport(self.api_url + path, headers)
        except LookupError:
            raise
        except (TimeoutError, socket.timeout):
            _fail("timeout")
        except Exception:
            _fail("transport_error")
        if type(status) is not int or status not in allowed:
            _fail("unexpected_http_%s" % (str(status) if type(status) is int else "invalid"))
        if not isinstance(body, (bytes, bytearray)) or len(body) > MAX_BODY:
            _fail("invalid_response")
        try:
            data = json.loads(bytes(body).decode("utf-8"))
        except (UnicodeDecodeError, ValueError):
            _fail("invalid_json")
        return status, data

    def release_state(self, tag):
        """Return ``absent`` only for a trusted 404 Not Found, ``exists`` for 200."""
        if not TAG_RE.fullmatch(tag or ""):
            _fail("invalid_tag")
        path = "/repos/%s/releases/tags/%s" % (self.repository, urllib.parse.quote(tag, safe=""))
        status, data = self._get(path, allowed=(200, 404))
        if status == 404:
            if not isinstance(data, dict) or data.get("message") != "Not Found":
                _fail("untrusted_404")
            return "absent"
        if not isinstance(data, dict) or data.get("tag_name") != tag or \
                not isinstance(data.get("draft"), bool):
            _fail("invalid_release_payload")
        return "exists"

    def tag_commit(self, tag):
        """Resolve lightweight/annotated tag to a commit SHA; strict HTTP 200 only."""
        if not TAG_RE.fullmatch(tag or ""):
            _fail("invalid_tag")
        base = "/repos/%s" % self.repository
        _, ref = self._get(base + "/git/ref/tags/" + urllib.parse.quote(tag, safe=""))
        obj = ref.get("object") if isinstance(ref, dict) else None
        if not isinstance(obj, dict) or not SHA_RE.fullmatch(str(obj.get("sha", ""))):
            _fail("invalid_tag_ref")
        if obj.get("type") == "commit":
            return obj["sha"]
        if obj.get("type") != "tag":
            _fail("unsupported_tag_object")
        _, annotated = self._get(base + "/git/tags/" + obj["sha"])
        target = annotated.get("object") if isinstance(annotated, dict) else None
        if not isinstance(target, dict) or target.get("type") != "commit" or \
                not SHA_RE.fullmatch(str(target.get("sha", ""))):
            _fail("tag_not_commit")
        return target["sha"]


def main(argv=None):
    args = list(sys.argv[1:] if argv is None else argv)
    if len(args) != 2 or args[0] not in ("release-state", "tag-commit"):
        print("::error::release lookup usage: release-lookup.py release-state|tag-commit <tag>", file=sys.stderr)
        return 2
    command, tag = args
    env = os.environ
    repository = env.get("GITHUB_REPOSITORY", "")
    token = env.get("GH_TOKEN") or env.get("GITHUB_TOKEN") or ""
    api_url = env.get("GITHUB_API_URL", TRUSTED_API_URL).rstrip("/")
    timeout = env.get("RELEASE_LOOKUP_TIMEOUT", "20")
    try:
        lookup = ReleaseLookup(repository, token, api_url, timeout)
        result = lookup.release_state(tag) if command == "release-state" else lookup.tag_commit(tag)
    except LookupError as exc:
        print("::error::release lookup failed closed: " + str(exc)[:64], file=sys.stderr)
        return 1
    except Exception:
        print("::error::release lookup failed closed: internal_error", file=sys.stderr)
        return 1
    print(result)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
