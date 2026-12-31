#!/usr/bin/env python3
"""Strict read-only GitHub Release/tag lookup for ci.yml.

Only prints ``absent``/``exists``/an exact 40-hex commit SHA. Never prints
response bodies, tokens or headers. All network access uses an explicit opener
that refuses every redirect before any second request can be sent. Only a
canonical https://api.github.com repository path is ever given an Authorization
header; the response URL must equal the original request URL exactly.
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
PATH_RE = re.compile(
    r"/repos/cyq114514/Re-BiliTerminal/"
    r"(?:releases/tags/[A-Za-z0-9._+-]+|git/ref/tags/[A-Za-z0-9._+-]+|git/tags/[0-9a-f]{40})\Z"
)
MAX_BODY = 65536


class LookupError(Exception):
    pass


def _fail(code):
    raise LookupError(code)


class _NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    """Reject every redirect at the handler stage; never issue a second request."""

    def https_response(self, req, response):
        # HTTPDefaultErrorHandler builds HTTPError with req.full_url, masking
        # a mismatched response URL. Check before HTTPErrorProcessor runs.
        if response.geturl() != req.full_url:
            response.close()
            _fail("response_url_mismatch")
        return response

    def _reject(self, req, fp, code, msg, headers):
        fp.close()
        _fail("redirect_forbidden")

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        _fail("redirect_forbidden")

    http_error_300 = _reject
    http_error_301 = _reject
    http_error_302 = _reject
    http_error_303 = _reject
    http_error_305 = _reject
    http_error_306 = _reject
    http_error_307 = _reject
    http_error_308 = _reject


def _read_body(response):
    # A bounded HTTPResponse.read() can return a short body without raising.
    lengths = response.headers.get_all("Content-Length", [])
    if lengths:
        if len(lengths) != 1 or "Transfer-Encoding" in response.headers or not re.fullmatch(
                r"[0-9]+", lengths[0]):
            _fail("invalid_content_length")
        size = int(lengths[0])
        if size > MAX_BODY:
            _fail("invalid_content_length")
    body = response.read(MAX_BODY + 1)
    if lengths and len(body) != size:
        _fail("incomplete_response")
    return body


def _parse_json_strict(body):
    if not isinstance(body, (bytes, bytearray)) or len(body) > MAX_BODY:
        _fail("invalid_response")

    def unique_object(pairs):
        result = {}
        for key, value in pairs:
            if key in result:
                _fail("duplicate_json_key")
            result[key] = value
        return result

    def reject_constant(_value):
        _fail("nonstandard_json_constant")

    try:
        text = bytes(body).decode("utf-8")
        return json.loads(text, object_pairs_hook=unique_object, parse_constant=reject_constant)
    except LookupError:
        raise
    except (UnicodeDecodeError, ValueError, RecursionError):
        _fail("invalid_json")


def _strict_sha(value):
    return type(value) is str and SHA_RE.fullmatch(value) is not None


class ReleaseLookup:
    def __init__(self, repository, token, api_url=TRUSTED_API_URL, timeout=20.0, handler=None):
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
        handlers = [_NoRedirectHandler()]
        if handler is not None:
            handlers.append(handler)
        self._opener = urllib.request.build_opener(*handlers)

    def _validated_url(self, path):
        if not isinstance(path, str) or not PATH_RE.fullmatch(path):
            _fail("invalid_request_path")
        url = self.api_url + path
        parts = urllib.parse.urlsplit(url)
        if (parts.scheme != "https" or parts.netloc != "api.github.com" or
                parts.username is not None or parts.password is not None or
                parts.query or parts.fragment or parts.path != path or
                not parts.path.startswith("/repos/%s/" % self.repository)):
            _fail("invalid_request_url")
        return url

    def _http(self, url, headers):
        # Validate canonical scheme/host/path again before attaching Authorization.
        parts = urllib.parse.urlsplit(url)
        if (parts.scheme != "https" or parts.netloc != "api.github.com" or
                parts.username is not None or parts.password is not None or
                parts.query or parts.fragment or not PATH_RE.fullmatch(parts.path) or
                not parts.path.startswith("/repos/%s/" % self.repository)):
            _fail("invalid_request_url")
        request = urllib.request.Request(url, headers=headers, method="GET")
        try:
            try:
                response = self._opener.open(request, timeout=self.timeout)
            except urllib.error.HTTPError as exc:
                response = exc
            with response:
                if response.geturl() != url:
                    _fail("response_url_mismatch")
                return response.code, _read_body(response)
        except LookupError:
            raise
        except (TimeoutError, socket.timeout):
            _fail("timeout")
        except urllib.error.URLError as exc:
            if isinstance(getattr(exc, "reason", None), (TimeoutError, socket.timeout)):
                _fail("timeout")
            _fail("transport_error")
        except Exception:
            _fail("transport_error")

    def _get(self, path, allowed=(200,)):
        url = self._validated_url(path)
        headers = {
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
            "Authorization": "Bearer " + self.token,
        }
        try:
            status, body = self._http(url, headers)
        except LookupError:
            raise
        except Exception:
            _fail("transport_error")
        if type(status) is not int or status not in allowed:
            _fail("unexpected_http_%s" % (str(status) if type(status) is int else "invalid"))
        return status, _parse_json_strict(body)

    def release_state(self, tag):
        """Return ``absent`` only for a trusted 404 Not Found, ``exists`` for 200."""
        if type(tag) is not str or not TAG_RE.fullmatch(tag):
            _fail("invalid_tag")
        path = "/repos/%s/releases/tags/%s" % (self.repository, urllib.parse.quote(tag, safe=""))
        status, data = self._get(path, allowed=(200, 404))
        if status == 404:
            if (not isinstance(data, dict) or data.get("message") != "Not Found" or
                    data.get("status", "404") != "404"):
                _fail("untrusted_404")
            return "absent"
        if not isinstance(data, dict) or type(data.get("tag_name")) is not str or \
                data.get("tag_name") != tag or type(data.get("draft")) is not bool:
            _fail("invalid_release_payload")
        return "exists"

    def tag_commit(self, tag):
        """Resolve one lightweight or single-layer annotated tag to a commit SHA."""
        if type(tag) is not str or not TAG_RE.fullmatch(tag):
            _fail("invalid_tag")
        base = "/repos/%s" % self.repository
        _, ref = self._get(base + "/git/ref/tags/" + urllib.parse.quote(tag, safe=""))
        if not isinstance(ref, dict) or ref.get("ref") != "refs/tags/" + tag:
            _fail("tag_ref_identity")
        obj = ref.get("object")
        if not isinstance(obj, dict):
            _fail("invalid_tag_ref")
        obj_type = obj.get("type")
        obj_sha = obj.get("sha")
        if type(obj_type) is not str or obj_type not in ("commit", "tag") or \
                not _strict_sha(obj_sha):
            _fail("invalid_tag_ref")
        if obj_type == "commit":
            return obj_sha
        # Single annotated layer only; nested tags and cycles are rejected, not guessed.
        _, annotated = self._get(base + "/git/tags/" + obj_sha)
        if not isinstance(annotated, dict):
            _fail("invalid_tag_object")
        if type(annotated.get("tag")) is not str or annotated.get("tag") != tag:
            _fail("tag_object_identity")
        if not _strict_sha(annotated.get("sha")) or annotated.get("sha") != obj_sha:
            _fail("tag_object_identity")
        target = annotated.get("object")
        if not isinstance(target, dict) or type(target.get("type")) is not str or \
                target.get("type") != "commit" or not _strict_sha(target.get("sha")):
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
    api_url = env.get("GITHUB_API_URL", TRUSTED_API_URL)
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
