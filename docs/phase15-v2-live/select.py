"""Chooses the 300 questions of the second paid comparison. usage: select.py CLADDER_DATA_DIR UNUSED600_JSONL OUT
CLadder v1 (MIT, github.com/causalNLP/cladder). Fixed before any paid call; the order is a hash, nobody picks."""
import collections, hashlib, itertools, json, pathlib, re, sys

data, opened, out = map(pathlib.Path, sys.argv[1:4])
here = pathlib.Path(__file__).resolve().parents[2] / "app/src/test/resources/metacog"
questions = json.loads((data / "cladder-v1-questions.json").read_text())
models = {m["model_id"]: m for m in json.loads((data / "cladder-v1-meta-models.json").read_text())}
SALT, PER_ANSWER, CLOSE = "eagle-p15v2-live-1", 15, 0.02
# In these stories the wording of the ETT question says the opposite of the label (seen by the independent auditor).
TWISTED = {"firing_employee", "simpson_vaccine", "vaccine_kills"}

used = {int(l.split("|")[0]) for l in (here / "cladder_models.txt").read_text().splitlines() if l and l[0] != "#"}
paid = {int(json.loads(l)["id"].split("-")[1]) for l in (here / "live_questions_1.txt").read_text().splitlines()}
opened_ids = {json.loads(l)["id"] for l in opened.read_text().splitlines()}
used |= {q["meta"]["model_id"] for q in questions if q["question_id"] in paid | opened_ids}


def world(m):
    names, arrows = set(), [a.split("->") for a in m["structure"].replace(" ", "").split(",")]
    for a in arrows: names |= set(a)
    order, tables = [], {}
    for key, value in m["params"].items():
        own, _, given = key[2:-1].partition("|")
        while not given and isinstance(value, list): value = value[0]
        tables[own.strip()] = ([g.strip() for g in given.split(",")] if given else [], value)
    while len(order) < len(names):
        order += [n for n in sorted(names) if n not in order and all(p in order for p in tables[n][0])]
    return order, tables, arrows


def chance(tables, name, row):
    parents, value = tables[name]
    for p in parents: value = value[row[p]]
    return value


def joint(order, tables, act):
    for values in itertools.product((0, 1), repeat=len(order)):
        row, p = dict(zip(order, values)), 1.0
        for n in order:
            if n in act: p *= row[n] == act[n]
            else: p *= chance(tables, n, row) if row[n] else 1 - chance(tables, n, row)
        yield row, p


def prob(order, tables, event, given={}, act={}):
    rows = [(r, p) for r, p in joint(order, tables, act) if all(r[k] == v for k, v in given.items())]
    return sum(p for r, p in rows if all(r[k] == v for k, v in event.items())) / sum(p for _, p in rows)


def nested(order, tables, x, y, outcome_arm, mediator_arm, mediators, treated=False):
    """E[Y(outcome_arm, M(mediator_arm))], over independent noise; with treated: only where X was 1."""
    total = weight = 0.0
    roots = [n for n in order if n != x and not tables[n][0]]
    for values in itertools.product((0, 1), repeat=len(roots)):
        base, p = dict(zip(roots, values)), 1.0
        for n in roots: p *= tables[n][1] if base[n] else 1 - tables[n][1]
        if treated: p *= chance(tables, x, base)
        weight += p
        inner = [n for n in order if n not in roots and n not in (x, y)]
        for more in itertools.product((0, 1), repeat=len(inner)):
            row, part = {**base, **dict(zip(inner, more))}, p
            for n in inner:
                c = chance(tables, n, {**row, x: mediator_arm if n in mediators else outcome_arm})
                part *= c if row[n] else 1 - c
            total += part * chance(tables, y, {**row, x: outcome_arm})
    return total / weight


def value(q):
    """The exact value behind the label, from the published model itself, not from Eagle's calculator."""
    m = q["meta"]; t = m["query_type"]; order, tables, _ = world(models[m["model_id"]])
    x, y = m.get("treatment", "X"), m.get("outcome", "Y")
    if t == "marginal": return prob(order, tables, {y: 1}) - 0.5
    if t == "correlation": return prob(order, tables, {y: 1}, {x: 1}) - prob(order, tables, {y: 1}, {x: 0})
    if t == "exp_away":
        c = {m["collider"]: 1}
        return prob(order, tables, {y: 1}, {**c, x: 1}) - prob(order, tables, {y: 1}, {**c, x: 0})
    if t == "ate": return prob(order, tables, {y: 1}, act={x: 1}) - prob(order, tables, {y: 1}, act={x: 0})
    if t == "ett": return nested(order, tables, x, y, 1, 1, [], True) - nested(order, tables, x, y, 0, 0, [], True)
    if t == "nde": return nested(order, tables, x, y, 1, 0, m["mediators"]) - nested(order, tables, x, y, 0, 0, m["mediators"])
    if t == "nie": return nested(order, tables, x, y, 0, 1, m["mediators"]) - nested(order, tables, x, y, 0, 0, m["mediators"])
    return None


def label(q, v):
    found = re.findall(r"increase the chance|decrease the chance|more likely|less likely|"
                       r"larger when|smaller when|increase when|decrease when|positively|negatively", q["question"].lower())
    assert len(found) == 1, q["question"]
    up = found[0].split()[0] in ("increase", "more", "larger", "positively")
    if q["meta"]["query_type"] == "ett": v = -v  # asked about the world without the cause
    return "yes" if (v > 0) == up else "no"


pool, dropped = collections.defaultdict(list), collections.Counter()
for q in questions:
    m = q["meta"]; t = m["query_type"]
    if m["model_id"] in used: continue
    if t == "ett" and m["story_id"] in TWISTED: dropped[t, "wording"] += 1; continue
    v = value(q)
    if v is not None and abs(v) < CLOSE: dropped[t, "too close to call after rounding"] += 1; continue
    if v is not None and label(q, v) != q["answer"]: dropped[t, "label contradicts its own model"] += 1; continue
    pool[t, q["answer"]].append(q)
chosen, models_taken = [], set()
for key in sorted(pool):
    ordered = sorted(pool[key], key=lambda q: hashlib.sha256(f"{SALT}:{q['question_id']}".encode()).hexdigest())
    took = 0
    for q in ordered:
        if took < PER_ANSWER and q["meta"]["model_id"] not in models_taken:
            chosen.append(q); models_taken.add(q["meta"]["model_id"]); took += 1
    print(*key, "available", len(ordered), "taken", took)
with out.open("w") as f:
    for q in chosen:
        text = " ".join(p.strip() for p in (models[q["meta"]["model_id"]]["background"], q["given_info"], q["question"]) if p.strip())
        f.write(json.dumps({"id": f"cladder-{q['question_id']}", "type": q["meta"]["query_type"], "graph": q["meta"]["graph_id"],
                            "truth": q["answer"], "text": text + " Answer with yes or no."}) + "\n")
print("chosen", len(chosen), "graphs", dict(collections.Counter(q["meta"]["graph_id"] for q in chosen)))
print("left out", {" / ".join(k): n for k, n in sorted(dropped.items())})
