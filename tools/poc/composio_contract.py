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



def search_diagnostic(client, key):
    user_id = "owner"  # ComposioClient.createSession; Composio review also filters on this identity.
    q = "read the latest emails from Gmail inbox"
    response = client.post("/tool_router/session", json={
        "user_id": user_id,
        "manage_connections": {"enable": True},
        "workbench": {"enable": False, "enable_tool_execution": False, "enable_proxy_execution": False},
        "proxy_execute": {"enable": False},
        "multi_account": {"enable": True, "require_explicit_selection": True},
        "instant": {"return_prices_in_search": True, "return_instant_charge": True},
    })
    ev, body = evidence(response, key)
    session = body.get("session_id")
    flags = (body.get("config") or {}).get("workbench") or {}
    if (not response.is_success or not isinstance(session, str)
            or not re.fullmatch(r"[A-Za-z0-9_-]{1,120}", session)
            or any(flags.get(k) is not False for k in ("enable", "tool_execution_enabled", "proxy_execution_enabled"))):
        print("STAGE_1:", json.dumps({"user_id": user_id, "session": ev, "safe_session": False}), flush=True)
        return {"stage_1": {"user_id": user_id, "session": ev, "safe_session": False}}
    base = f"/tool_router/session/{session}"
    catalog = {}
    for name, params in (("targeted", {"toolkits": "gmail"}), ("default", {})):
        r = client.get(f"{base}/toolkits", params=params)
        info, doc = evidence(r, key)
        entries = [x for x in (doc.get("items") or []) if isinstance(x, dict)]
        gmail = next((x for x in entries if x.get("slug") == "gmail"), None)
        catalog[name] = (entries, info)
        account = gmail.get("connected_account") if gmail else None
        status = account.get("status") if isinstance(account, dict) else None
        info.update({
            "item_count": len(entries),
            "gmail_present": gmail is not None,
            "gmail_enabled": gmail.get("enabled") if gmail else None,
            "gmail_account_status": status if status in (
                "ACTIVE", "INITIATED", "INITIALIZING", "FAILED", "EXPIRED", "INACTIVE", "REVOKED", "DISABLED"
            ) else None,
            "gmail_has_account_object": isinstance(account, dict),
            "gmail_account_disabled": isinstance(account, dict) and account.get("is_disabled") is True,
        })
    stage1 = {"user_id": user_id, "session_http": response.status_code,
              "targeted": catalog["targeted"][1], "default": catalog["default"][1]}
    print("STAGE_1:", json.dumps(stage1), flush=True)
    r = client.post(f"{base}/search", json={"queries": [{"use_case": q}]})
    info, body = evidence(r, key)
    ident = lambda s: isinstance(s, str) and bool(re.fullmatch(r"[A-Za-z0-9_-]{1,120}", s))
    native = lambda s: isinstance(s, str) and bool(re.fullmatch(r"[A-Z][A-Z0-9_]{1,119}", s))
    compact = lambda x: json.dumps(x, ensure_ascii=False, separators=(",", ":"))
    scale = lambda x: len(compact(x).encode("utf-16-le")) // 2
    schemas = body.get("tool_schemas")
    rows = schemas if isinstance(schemas, dict) else {}
    recommendations = set()

    def collect(value):
        if isinstance(value, dict):
            for field, item in value.items():
                if field in ("tool_slug", "slug", "tool", "primary_tool_slugs", "related_tool_slugs", "tool_slugs"):
                    for slug in (item if isinstance(item, list) else [item]):
                        if native(slug):
                            recommendations.add(slug)
                if isinstance(item, (dict, list)):
                    collect(item)
        elif isinstance(value, list):
            for item in value:
                collect(item)

    collect(body.get("results"))
    # IDs and schema shape only. Do not expose schemas, descriptions, tokens, addresses or account IDs.
    stage2 = {"query": q, "http_status": r.status_code, "success": body.get("success") is True,
              "tool_schemas_count": len(rows), "tool_schemas_ids": [x for x in rows if native(x)],
              "recommendation_ids": sorted(recommendations),
              "known_response_keys": sorted(set(body) & {"data", "error", "results", "success", "tool_schemas",
                                                        "toolkit_connection_statuses", "total_tools_found"})}
    if not r.is_success:
        stage2["error"] = info
    print("STAGE_2:", json.dumps(stage2), flush=True)
    valid = []
    parser_drops = {}
    observed = {}
    for idx, (slug, row) in enumerate(rows.items()):
        if not native(slug):
            continue
        row = row if isinstance(row, dict) else {}
        toolkit = row.get("toolkit")
        inner_slug = row.get("tool_slug")
        schema = row.get("input_schema")
        observed[slug] = {
            "toolkit": toolkit if ident(toolkit) else None,
            "nested_toolkit_slug": (toolkit or {}).get("slug") if isinstance(toolkit, dict) and
                ident(toolkit.get("slug")) else None,
            "has_matching_tool_slug": inner_slug == slug,
            "has_slug_alias": row.get("slug") == slug,
            "has_input_schema": isinstance(schema, dict),
            "has_input_parameters": isinstance(row.get("input_parameters"), dict),
            "has_parameters": isinstance(row.get("parameters"), dict),
            "schema_type_is_object": isinstance(schema, dict) and schema.get("type") == "object",
            "schema_chars": scale(schema) if isinstance(schema, dict) else None,
        }
        reasons = []
        if idx >= 100:
            reasons.append("first_100_schema_keys")
        if not isinstance(schema, dict):
            reasons.append("input_schema_missing_or_not_object")
        if inner_slug != slug:
            reasons.append("tool_slug_mismatch_or_missing")
        if not ident(toolkit):
            reasons.append("toolkit_not_valid_string")
        if isinstance(schema, dict) and schema.get("type") != "object":
            reasons.append("input_schema_type_not_object")
        if isinstance(schema, dict) and scale(schema) > 8000:
            reasons.append("input_schema_over_8000")
        if not reasons and len(valid) >= 20:
            reasons.append("first_20_parsed_hits")
        if reasons:
            parser_drops[slug] = reasons
        elif body.get("success") is True and body.get("error") is None:
            valid.append((slug, toolkit, schema, row.get("description", "")))
    stages = {}
    for label, (entries, _) in list(catalog.items()) + [("normalized_" + k, v) for k, v in catalog.items()]:
        canonical = (lambda slug: slug.lower()) if label.startswith("normalized_") else (lambda slug: slug)
        known = {canonical(a["slug"]): a for a in entries if a.get("enabled") is True and ident(a.get("slug"))
                 and not a["slug"].upper().startswith("COMPOSIO_")}
        used = 0
        kept, drops = [], {}
        available = []
        for slug, toolkit, schema, description in valid:
            toolkit = canonical(toolkit)
            if toolkit not in known:
                drops[slug] = "toolkit_missing_or_disabled_in_catalog"
            elif slug.upper().startswith("COMPOSIO_"):
                drops[slug] = "reserved_meta_tool"
            else:
                entry = known[toolkit]
                account = entry.get("connected_account")
                connected = isinstance(account, dict) and account.get("status") == "ACTIVE" and account.get("is_disabled") is not True
                no_auth = entry.get("is_no_auth") is True
                connection = ("not_required" if no_auth else "connected" if connected else
                              "not_connected" if "connected_account" in entry and account is None else "unknown")
                available.append((slug, toolkit, schema, description, connected, no_auth, connection))
        for slug, toolkit, schema, description, connected, no_auth, connection in sorted(
                available, key=lambda x: x[4] or x[5], reverse=True):
            item = {"tool_slug": slug, "toolkit": toolkit, "description": str(description)[:500], "input_schema": schema,
                    "connected": connected, "connection_status": connection, "no_auth": no_auth}
            size = scale(item) + 1
            if used + size > 6500:
                drops[slug] = "serialized_tool_budget_6500"
            else:
                kept.append(slug)
                used += size
        stages[label] = {"kept": kept, "drops": drops, "used_chars": used}
    stage3 = {"observed": observed, "client_drops": parser_drops, "client_kept": [x[0] for x in valid],
              "module_results": stages}
    print("STAGE_3:", json.dumps(stage3), flush=True)
    return {"stage_1": stage1, "stage_2": stage2, "stage_3": stage3}


def gmail_fetch_diagnostic(client):
    response = client.post("/tool_router/session", json={
        "user_id": "owner",
        "manage_connections": {"enable": True},
        "workbench": {"enable": False, "enable_tool_execution": False, "enable_proxy_execution": False},
        "proxy_execute": {"enable": False},
        "multi_account": {"enable": True, "require_explicit_selection": True},
        "instant": {"return_prices_in_search": True, "return_instant_charge": True},
    })
    session = response.json()
    sid = session.get("session_id")
    cfg = session.get("config") or {}
    wb = cfg.get("workbench") or {}
    ma = cfg.get("multi_account") or {}
    print(json.dumps({"create HTTP":response.status_code,"workbench":["enable" in wb,wb.get("enable") is False,wb.get("tool_execution_enabled") is False,wb.get("proxy_execution_enabled") is False],"multi_account":[ma.get("enable") is True,ma.get("require_explicit_selection") is True]}), flush=True)
    if (not response.is_success or not isinstance(sid, str)
            or not re.fullmatch(r"[A-Za-z0-9_-]{1,120}", sid)
            or any(wb.get(k) is not False for k in ("enable", "tool_execution_enabled", "proxy_execution_enabled"))
            or ma.get("enable") is not True or ma.get("require_explicit_selection") is not True):
        return {"preflight":"create_session_flags","HTTP status":response.status_code}
    base = f"/tool_router/session/{sid}"
    response = client.get(f"{base}/toolkits", params={"toolkits": "gmail"})
    if not response.is_success:
        return {"preflight":"toolkits_http","HTTP status":response.status_code}
    rows = [x for x in response.json().get("items", []) if isinstance(x, dict)
            and x.get("slug") == "gmail" and x.get("enabled") is True]
    if len(rows) != 1:
        return {"preflight":"toolkit_row_count","HTTP status":response.status_code}
    linked = rows[0].get("connected_account")
    if not isinstance(linked, dict) or linked.get("status") != "ACTIVE" or linked.get("is_disabled") is True:
        return {"preflight":"toolkit_active","HTTP status":response.status_code}
    response = client.get("/connected_accounts", params={
        "toolkit_slugs": "gmail", "user_ids": "owner", "statuses": "ACTIVE", "limit": "25",
    })
    if not response.is_success:
        return {"preflight":"accounts_http","HTTP status":response.status_code}
    accounts = response.json()
    def id_kind(value):
        return next((prefix for prefix in ("coup_", "ca_", "ac_") if isinstance(value, str) and value.startswith(prefix)), "other-or-missing")
    def account_shape(x):
        linked_id = linked.get("id")
        slug = (x.get("toolkit") or {}).get("slug")
        return {"status_active": x.get("status") == "ACTIVE", "owner_matches": x.get("user_id") == "owner",
                "disabled_false": x.get("is_disabled") is False, "disabled_key_present": "is_disabled" in x,
                "gmail_exact": slug == "gmail", "gmail_case_folded": isinstance(slug, str) and slug.lower() == "gmail",
                "id_format": id_kind(x.get("id")), "catalog_id_matches": linked_id is not None and linked_id == x.get("id")}
    print(json.dumps({"account_envelope_keys": sorted(k for k in accounts if k in ("data", "items", "next_cursor", "total_pages", "current_page")),
                      "has_next": bool(accounts.get("next_cursor")),
                      "linked_id_format": id_kind(linked.get("id")),
                      "linked_account_id_format": id_kind(linked.get("connected_account_id")),
                      "items": [account_shape(x) for x in accounts.get("items", []) if isinstance(x, dict)]}), flush=True)
    tool = client.get("/tools/GMAIL_FETCH_EMAILS", params={"include_pricing": "true"})
    tool_doc = tool.json() if tool.is_success else {}
    def schema_paths(node, level=0):
        if not isinstance(node, dict) or level > 5:
            return []
        props = node.get("properties") or {}
        return [[k, schema_paths(v, level+1)] for k,v in props.items()] + schema_paths(node.get("items"), level+1)
    print(json.dumps({"output_schema_paths": {k:schema_paths(tool_doc[k]) for k in ("output_schema","output_parameters","response_schema") if k in tool_doc}}), flush=True)
    catalog = client.get("/toolkits/gmail")
    cat_doc = catalog.json() if catalog.is_success else {}
    print(json.dumps({"tool_http": tool.status_code, "tool_name_matches": tool_doc.get("slug") == "GMAIL_FETCH_EMAILS",
                      "toolkit_matches": (tool_doc.get("toolkit") or {}).get("slug") == "gmail",
                      "has_read_only_tag": "readOnlyHint" in (tool_doc.get("tags") or []),
                      "has_write_tag": any(tag in (tool_doc.get("tags") or []) for tag in ("createHint","updateHint","destructiveHint")),
                      "price_field": "price" in tool_doc or "price" in (tool_doc.get("instant") or {}),
                      "instant_charge_field": "instant_charge" in tool_doc or "instant_charge" in (tool_doc.get("instant") or {}),
                      "catalog_http": catalog.status_code, "catalog_native": cat_doc.get("type") == "native",
                      "catalog_api": cat_doc.get("toolkit_type") == "api", "catalog_enabled": cat_doc.get("enabled") is True,
                      "tool_input_has_max_results": "max_results" in ((tool_doc.get("input_parameters") or {}).get("properties") or {})}), flush=True)
    active = [x.get("id") for x in accounts.get("items", []) if isinstance(x, dict) and
              x.get("user_id") == "owner" and x.get("status") == "ACTIVE" and x.get("is_disabled") is False
              and (x.get("toolkit") or {}).get("slug") == "gmail"]
    if (accounts.get("next_cursor") or len(active) != 1 or not isinstance(active[0], str)
            or not re.fullmatch(r"(?:coup_|ca_)[A-Za-z0-9_-]{1,115}", active[0])
            or (linked.get("id") is not None and linked.get("id") != active[0])):
        return {"preflight":"account_match","HTTP status":response.status_code}
    check = client.get(base)
    check_cfg = check.json().get("config", {}) if check.is_success else {}
    check_ma = check_cfg.get("multi_account") or {}
    check_wb = check_cfg.get("workbench") or {}
    version = tool_doc.get("version")
    categories = [x.get("slug") for x in (cat_doc.get("meta") or {}).get("categories", []) if isinstance(x, dict)]
    non_financial = not any(x in {"payments","payment-processing","finance","banking","billing","invoicing",
        "proposal-invoice-management","accounting","commerce","ecommerce","shopping-checkout","trading",
        "crypto","cryptocurrency","gambling","betting","securities"} for x in categories)
    return {"preflight":"all_matched","execute":"not called","review":{
        "version_valid":isinstance(version,str) and bool(re.fullmatch(r"[A-Za-z0-9_-]{1,120}", version)),
        "tool_not_deprecated":tool_doc.get("is_deprecated") is not True,
        "categories_nonempty":bool(categories),"non_financial":non_financial,"config_http":check.status_code,
        "explicit_account_selection":check_ma.get("enable") is True and check_ma.get("require_explicit_selection") is True,
        "workbench_disabled":all(check_wb.get(k) is False for k in ("enable","tool_execution_enabled","proxy_execution_enabled"))}}

if __name__ == "__main__":
    key = os.environ.get("COMPOSIO_API_KEY")
    if not key:
        sys.exit(2)
    try:
        with httpx.Client(base_url=BASE, headers={"x-api-key": key}, follow_redirects=False, timeout=25) as client:
            print(json.dumps(gmail_fetch_diagnostic(client)), flush=True)
    except (httpx.RequestError, ValueError, TypeError, AttributeError):
        print("Metadata preflight failed without calling execute.", flush=True)
        sys.exit(1)
