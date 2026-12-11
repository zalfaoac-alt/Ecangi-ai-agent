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
        "workbench": {"enable": False, "enable_tool_execution": False, "enable_proxy_execution": False},
        "proxy_execute": {"enable": False},
        "multi_account": {"enable": True, "require_explicit_selection": True},
        "instant": {"return_prices_in_search": True, "return_instant_charge": True},
    })
    session_ev, payload = evidence(session, key)
    session_id = payload.get("session_id")
    config = payload.get("config")
    workbench = config.get("workbench") if isinstance(config, dict) else None
    workbench_flags = {
        name: workbench.get(name) if isinstance(workbench, dict) and isinstance(workbench.get(name), bool) else None
        for name in ("enable", "tool_execution_enabled", "proxy_execution_enabled")
    }
    session_ev["workbench_flags"] = workbench_flags
    session_ev["session_id_matches_contract"] = (
        isinstance(session_id, str) and bool(re.fullmatch(r"[A-Za-z0-9_-]{1,120}", session_id))
    )
    session_ev["eagle_would_block_before_link"] = (
        not session.is_success or not session_ev["session_id_matches_contract"]
        or any(flag is not False for flag in workbench_flags.values())
    )
    session_ev["top_level_keys"] = [k for k in ("session_id", "config", "config_version", "data") if k in payload]
    print("SESSION:", json.dumps(session_ev), flush=True)
    if not session.is_success or not session_ev["session_id_matches_contract"]:
        return {"create_session": session_ev, "blocked_before_link": True}
    # Diagnostic only: the first-party link endpoint creates OAuth URLs, never runs tools.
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
    try:
        catalog = f"/tool_router/session/{session_id}/toolkits"
        session_check = client.get(f"/tool_router/session/{session_id}")
        check_info, check_body = evidence(session_check, key)
        check_config = check_body.get("config") or {}
        check_wb = check_config.get("workbench") or {}
        check_info["workbench_flags"] = {
            k: check_wb.get(k) if isinstance(check_wb.get(k), bool) else None for k in workbench_flags
        }
        check_proxy = check_config.get("proxy_execute") or {}
        check_info["proxy_enabled"] = check_proxy.get("enable") if isinstance(check_proxy.get("enable"), bool) else None
        meta_tools = payload.get("tool_router_tools") or []
        check_info["remote_tools_offered"] = [
            name for name in ("COMPOSIO_REMOTE_WORKBENCH", "COMPOSIO_REMOTE_BASH_TOOL", "COMPOSIO_PROXY_EXECUTE")
            if name in meta_tools
        ]
        results["session_check"] = check_info
        for label, params in (("default_page", {}), ("filtered_page", {"toolkits": ",".join(TOOLKITS)})):
            cat = client.get(catalog, params=params)
            info, payload = evidence(cat, key)
            items = payload.get("items")
            items = items if isinstance(items, list) else []
            info["item_count"] = len(items)
            info["more_pages"] = bool(payload.get("next_cursor"))
            info["matches"] = {
                row["slug"]: {"enabled": row.get("enabled") is True, "is_no_auth": row.get("is_no_auth") is True}
                for row in items if isinstance(row, dict) and row.get("slug") in TOOLKITS
            }
            results[label] = info
    except httpx.RequestError as exc:
        results["catalog_error"] = type(exc).__name__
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
