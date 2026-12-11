"""Composio session contract probe for EAGLE (PoC, Dec 11 2026).

Records the REST calls the official SDK makes for a session: method, path, status, and the SHAPE of request and
response bodies (key names and value types only). No key, header, token, URL value or personal content is written.
The key comes only from the COMPOSIO_API_KEY environment variable (a GitHub Actions secret).
"""
import json
import os
import sys

import httpx

LOG = []
_orig_send = httpx.Client.send


def shape(v, depth=0):
    if depth > 6:
        return "..."
    if isinstance(v, dict):
        return {k: shape(x, depth + 1) for k, x in list(v.items())[:60]}
    if isinstance(v, list):
        return [shape(v[0], depth + 1)] if v else []
    if isinstance(v, bool):
        return "bool"
    if isinstance(v, (int, float)):
        return "number"
    if v is None:
        return None
    return "str"


def _send(self, request, **kw):
    resp = _orig_send(self, request, **kw)
    try:
        body = json.loads(request.content or b"null")
    except Exception:
        body = "non-json"
    try:
        rj = resp.json()
    except Exception:
        rj = "non-json"
    LOG.append({"method": request.method, "path": request.url.path, "status": resp.status_code,
                "request": shape(body), "response": shape(rj)})
    return resp


httpx.Client.send = _send


def step(name, fn):
    try:
        out = fn()
        print(f"STEP {name}: OK")
        return out
    except Exception as e:  # report the failing boundary without secrets
        print(f"STEP {name}: FAILED {type(e).__name__}: {str(e)[:300]}")
        return None


def main():
    if not os.environ.get("COMPOSIO_API_KEY"):
        print("COMPOSIO_API_KEY secret is missing")
        sys.exit(2)
    from composio import Composio

    c = Composio()
    s = step("create_session", lambda: c.create(user_id="eagle-poc-owner"))
    if s is None:
        sys.exit(1)
    found = step("search", lambda: s.search(query="send an email"))
    step("toolkits", lambda: s.toolkits())
    step("execute_meta_search", lambda: s.execute_meta("COMPOSIO_SEARCH_TOOLS",
                                                       arguments={"queries": [{"use_case": "create a document"}]}))
    step("authorize_gmail_link", lambda: s.authorize("gmail"))
    # Public catalogue names only (tool and toolkit slugs), to show discovery works without a fixed app list.
    slugs = []
    try:
        data = found.model_dump() if hasattr(found, "model_dump") else dict(found)
        for r in data.get("results", [])[:3]:
            slugs += r.get("primary_tool_slugs", [])[:5]
    except Exception:
        pass
    os.makedirs("poc-out", exist_ok=True)
    with open("poc-out/composio_contract.json", "w") as f:
        json.dump({"sdk": "composio", "calls": LOG, "discovered_tool_slugs": slugs}, f, indent=1)
    print("CALLS:", json.dumps([{k: c_[k] for k in ("method", "path", "status")} for c_ in LOG]))
    print("DISCOVERED:", slugs)


if __name__ == "__main__":
    main()
