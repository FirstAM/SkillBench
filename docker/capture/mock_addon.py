# mitmproxy addon: offline dataset-driven mock + request log.
#
# For every intercepted request:
#   - find the first matching rule in MOCKS_FILE and reply with its canned response;
#   - otherwise reply 599 "unmocked" — the request is NEVER forwarded upstream,
#     so the run stays fully offline and unmocked calls are visible as failures.
# Every request (matched or not) is appended to CAPTURE_LOG as one JSON line.

import json
import os
import re
import time

from mitmproxy import http

MOCKS_FILE = os.environ.get("MOCKS_FILE", "/capture/mocks.json")
CAPTURE_LOG = os.environ.get("CAPTURE_LOG", "/capture/requests.jsonl")


def _load_mocks():
    try:
        with open(MOCKS_FILE) as f:
            return json.load(f)
    except FileNotFoundError:
        return []


MOCKS = _load_mocks()


def _log(entry):
    with open(CAPTURE_LOG, "a") as f:
        f.write(json.dumps(entry, ensure_ascii=False) + "\n")


def _matches(rule, flow):
    m = rule.get("match", {})
    if "method" in m and m["method"].upper() != flow.request.method:
        return False
    if "url" in m and not re.search(m["url"], flow.request.pretty_url):
        return False
    return True


def request(flow: http.HTTPFlow):
    url = flow.request.pretty_url
    for rule in MOCKS:
        if _matches(rule, flow):
            resp = rule.get("response", {})
            body = resp.get("body", "")
            if not isinstance(body, str):
                body = json.dumps(body, ensure_ascii=False)
            status = resp.get("status", 200)
            headers = resp.get("headers", {"content-type": "application/json"})
            flow.response = http.Response.make(status, body.encode(), headers)
            _log({"ts": time.time(), "method": flow.request.method, "url": url,
                  "matched": True, "status": status})
            return

    # No rule matched → fail offline (do not forward), record as unmocked.
    flow.response = http.Response.make(
        599,
        json.dumps({"error": "unmocked request", "url": url}).encode(),
        {"content-type": "application/json"},
    )
    _log({"ts": time.time(), "method": flow.request.method, "url": url,
          "matched": False, "status": 599})
