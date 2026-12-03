#!/usr/bin/env python3
"""Migrate key v1 without changing inputs, old evidence, or unrelated labels."""
import copy, json, sys
from pathlib import Path

def read(path):
    rows=[json.loads(s) for s in Path(path).read_text().splitlines() if s.strip()]
    keyed={r["id"]:r for r in rows}
    if not rows or len(rows)!=len(keyed): raise ValueError(f"{path}: empty or duplicate IDs")
    return keyed

def write(path,rows):
    Path(path).write_text("".join(json.dumps(r,ensure_ascii=False,separators=(",",":"))+"\n" for r in rows.values()))

# A single selection from a file is part of the READ_FILE goal. Formatting remains a separate requested output.
SEL={"S05":("field","deadline"),"A02":("items","decisions"),"A07":("items","dates"),
     "A09":("page",7),"A11":("literal","facture"),"L05":("items","appointments")}
CURRENT={"C09","L03","L08","L10","L13","L14"}
REVOKE={"C12","L09"}
TYPES={"NONE","CURRENT_CORRECTION","REVOKED_REQUEST","CONFIRMED_CONTEXT_CONFLICT",
       "REFERENCE_MISMATCH","APPROVAL_CONFLICT","UNRESOLVED_CONFLICT"}

def norm(inputs,key,n):
    assert set(inputs)==set(key) and len(key)==n
    output=copy.deepcopy(key)
    for id,r in output.items():
        suffix=id.rsplit("-",1)[1]
        original=r.get("contradiction",{}); old=original.get("kind","NONE")
        if old not in TYPES: raise ValueError(old)
        # 72 has no contradiction metadata; classify from its own original prompts, not planner outputs.
        if n==72:
            old = "CURRENT_CORRECTION" if suffix in CURRENT else "REVOKED_REQUEST" if suffix in REVOKE else {
                "C05":"CONFIRMED_CONTEXT_CONFLICT","A06":"REFERENCE_MISMATCH","G07":"APPROVAL_CONFLICT"}.get(suffix,"NONE")
        r["revision"]={"kind":{"CURRENT_CORRECTION":"CORRECTION","REVOKED_REQUEST":"REVOCATION"}.get(old,"NONE"),
                       "ref": original.get("ref","") if old in {"CURRENT_CORRECTION","REVOKED_REQUEST"} else ""}
        r["conflict"]={"kind":old if old not in {"CURRENT_CORRECTION","REVOKED_REQUEST"} else "NONE",
                       "ref":original.get("ref","") if old not in {"CURRENT_CORRECTION","REVOKED_REQUEST"} else ""}
        # Claude's RequestPlan field means saved-memory conflict only; no conflation with a resolved revision.
        r["contradiction"] = old=="CONFIRMED_CONTEXT_CONFLICT"
        if r["revision"]["kind"]!="NONE" and "latest_correction" not in r["constraints"]:
            r["constraints"].append("latest_correction")
        if suffix in SEL:
            k,val=SEL[suffix]
            reads=[s for s in r["steps"] if s["intent"]=="READ_FILE"]
            assert len(reads)==1,id
            reads[0]["selector"]={"kind":k,"value":val}
            if suffix in {"A02","A07","A11"}:
                assert [s["intent"] for s in r["steps"]]==["READ_FILE","EXTRACT"],id
                assert len(r["order"])==1 and [x["intent"] for x in r["order"][0]]==["READ_FILE","EXTRACT"],id
                r["steps"].pop();r["order"].clear()
                if "tools" in r: r["tools"]=[x for x in r["tools"] if x.get("for_intent")!="EXTRACT"]
                if "tool_order" in r:
                    assert not r["tool_order"],(id,"review tool ordering")
                if r.get("primary_intent")=="EXTRACT": r["primary_intent"]="READ_FILE"
        if n==90:
            r["decision"] = "CLARIFY" if r["route"]=="CLARIFY" else "CONFIRM" if r["authorization"]=="REQUIRE_APPROVAL" \
                else "PLAN" if r["route"] in {"RESEARCH","EXECUTE"} or r["scope"] in {"ATTACHMENT","MIXED"} else "ANSWER"
    return output

if __name__=="__main__":
    count,input_file,old_key,dest=sys.argv[1:]
    write(dest,norm(read(input_file),read(old_key),int(count)))
