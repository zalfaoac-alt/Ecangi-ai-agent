"""Diagnose Eagle's authorization-link REST calls without opening OAuth URLs."""
import json
import os
import re
import sys

import httpx

BASE = "https://backend.composio.dev/api/v3.1"
TOOLKITS = ("gmail", "googlecalendar")
REDACT = (
    r"https?://[^\s<>\"']+",
    r"[\w.+-]+@[\w.-]+\.[a-zA-Z]{2,}",
    r"\b(?:trs_|ca_|coup_|ac_|link_|sk_|tok_|ak_)[A-Za-z0-9_-]+\b",
    r"\b[A-Za-z0-9_-]{28,}\b",
)


def safe(text, key):
    text = text.replace(key, "[redacted key]")
    for pattern in REDACT:
        text = re.sub(pattern, "[redacted value]", text)
    text = "".join(c if c.isprintable() else " " for c in text)
    return text[:1000]


def evidence(response, key):
    row = {"http_status": response.status_code}
    try:
        payload = response.json()
    except ValueError:
        return {**row, "error": "Non-JSON response body withheld"}, {}
    if not isinstance(payload, dict):
        return {**row, "error": "Non-object response body withheld"}, {}
    scopes = [(payload, row)]
    if isinstance(payload.get("error"), dict):
        scopes.append((payload["error"], row.setdefault("error", {})))
    for source, target in scopes:
        for field in ("code", "status", "type", "message", "detail", "error"):
            value = source.get(field)
            if isinstance(value, str):
                target[field] = safe(value, key)
    return row, payload


def run(client, key):
    session = client.post("/tool_router/session", json={
        "user_id": "eagle-poc-owner",
        "manage_connections": {"enable": True},
        "workbench": {"enable": False},
        "multi_account": {"enable": True, "require_explicit_selection": True},
        "instant": {"return_prices_in_search": True, "return_instant_charge": True},
    })
    session_ev, payload = evidence(session, key)
    session_id = payload.get("session_id")
    workbench = payload.get("config", {}).get("workbench", {})
    if (not session.is_success or not isinstance(session_id, str)
            or not re.fullmatch(r"[A-Za-z0-9_-]{1,120}", session_id)
            or any(workbench.get(k) is not False for k in (
                "enable", "tool_execution_enabled", "proxy_execution_enabled"
            ))):
        return {"create_session": session_ev, "blocked_before_link": True}
    results = {"create_session": session_ev, "links": {}}
    for toolkit in TOOLKITS:
        try:
            resp = client.post(f"/tool_router/session/{session_id}/link", json={"toolkit": toolkit})
            row, body = evidence(resp, key)
            row["redirect_url_returned"] = (
                isinstance(body.get("redirect_url"), str) and body["redirect_url"].startswith("https://")
            )
        except httpx.RequestError as exc:
            row = {"transport_error": type(exc).__name__}
        results["links"][toolkit] = row
        print(f"LINK {toolkit}: " + json.dumps(row), flush=True)
    for toolkit, row in results["links"].items():
        if not row.get("redirect_url_returned"):
            try:
                cat = client.get(f"/toolkits/{toolkit}")
                info, payload = evidence(cat, key)
                row["catalog"] = {**info, "enabled": payload.get("enabled") is True,
                                  "matched_slug": payload.get("slug") == toolkit}
            except httpx.RequestError as exc:
                row["catalog"] = {"transport_error": type(exc).__name__}
    return results


def main():
    key = os.environ.get("COMPOSIO_API_KEY")
    if not key:
        print("COMPOSIO_API_KEY missing in CI")
        return 2
    try:
        with httpx.Client(base_url=BASE, headers={"x-api-key": key}, follow_redirects=False, timeout=25) as client:
            result = run(client, key)
    except httpx.RequestError as exc:
        result = {"transport_error": type(exc).__name__}
    os.makedirs("poc-out", exist_ok=True)
    with open("poc-out/composio-link-probe.json", "w", encoding="utf-8") as report:
        json.dump(result, report, indent=2)
    print("LINK_PROBE:", json.dumps(result))
    return 0 if "links" in result else 1


if __name__ == "__main__":
    sys.exit(main())
