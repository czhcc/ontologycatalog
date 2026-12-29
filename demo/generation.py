"""Stage 4 HTTP regression. Requires the six read-only hr tables from demo/init.sql."""
import json
import os
from copy import deepcopy
from urllib import error, request
from uuid import uuid4

from session import login

client = login()
api = os.getenv("OC_TEST_URL", "http://127.0.0.1:8080") + "/api"
domain = "gen-" + uuid4().hex[:12]
base = "/domains/" + domain


def call(path, data=None, status=200, method=None):
    req = request.Request(api + path, method=method or ("POST" if data is not None else "GET"),
                          headers={"Content-Type": "application/json"},
                          data=None if data is None else json.dumps(data).encode())
    try:
        response = client.open(req, timeout=25)
    except error.HTTPError as exc:
        response = exc
    with response:
        body = response.read().decode()
        assert response.status == status, (path, status, response.status, body[:600])
        return json.loads(body)


def generate(operation, version, data, status=200):
    return call(base + "/generation/" + operation + "?expected=" + str(version), data, status)


def by(items, key, value):
    return next(x for x in items if x[key] == value)


def table(name):
    return by(plans, "table", "hr." + name)


def col(name, column):
    return by(table(name)["columns"], "column", column)


tables = ["hr." + t for t in ("people", "contact", "members", "departments", "projects", "employment")]
metadata = call("/generation/tables")
assert by(metadata, "table", "hr.people")["indexes"][0]["primaryKey"]
generate("analyze", 0, tables + ["missing.invisible"], 400)
plans = generate("analyze", 0, tables)
assert table("members")["role"] == "JOIN" and not table("members")["connect"]
assert table("employment")["role"] == "EDGE"
assert not col("people", "dept_id")["enabled"]
assert col("people", "dept_id")["target"] == "hr.departments"
assert table("contact")["mergeInto"] == "hr.people"
table("contact")["role"] = "MERGE"
table("people")["label"] = "人员"
col("people", "full_name")["name"] = "name"
for entry in plans:
    if entry["role"] in ("JOIN", "EDGE"):
        entry["connect"] = True
    for f in entry["columns"]:
        if f["target"]:
            f["enabled"] = True
table("members")["link"].update(name="projects", inverse="members")
table("employment")["link"].update(name="jobHistory", inverse="previousEmployees")
col("people", "dept_id")["link"].update(name="department", inverse="employees")
# Leave one attribute for incremental generation.
col("employment", "since")["include"] = False
bad = deepcopy(plans)
by(bad, "table", "hr.projects")["name"] = "Person"
generate("preview", 0, {"plans": bad}, 400)
call(base, status=404)
data = {"plans": plans, "subtitle": "人员管理", "description": "人员与任职记录"}
preview = generate("preview", 0, data)
assert preview["preview"]["model"]["subtitle"] == data["subtitle"]
data["token"] = preview["token"]
assert len(preview["preview"]["model"]["objects"]) == 4
assert len(preview["preview"]["model"]["links"]) == 5
generate("draft", 0, dict(data, subtitle="未确认的名称"), 400)
tampered = deepcopy(data)
by(tampered["plans"], "table", "hr.people")["label"] = "unconfirmed"
generate("draft", 0, tampered, 400)
call(base, status=404)
draft = generate("draft", 0, data)
assert draft["revision"] == 1 and not draft["published"]
generate("draft", 0, data, 409)
call(base + "?live=true", status=404)
m = draft["model"]
assert m["subtitle"] == data["subtitle"] and m["description"] == data["description"]
person = by(m["objects"], "name", "Person")
assert len(person["sources"]) == 2
person["label"] = "人工定义的人员"
by(person["properties"], "name", "name")["label"] = "中文姓名"
call(base + "?expected=1&publish=true", m, method="PUT")
# Unselected tables can supply link targets without adding their missing columns.
partial = generate("analyze", 2, ["hr.people"])
assert len(partial) == 1
assert by(partial[0]["columns"], "column", "dept_id")["target"] == "hr.departments"
assert not generate("preview", 2, {"plans": partial})["preview"]["changes"]
plans = generate("analyze", 2, tables)
preview = generate("preview", 2, {"plans": plans})
assert [c["source"] for c in preview["preview"]["changes"]] == ["hr.employment.since"]
increment = generate("draft", 2, {"plans": plans, "token": preview["token"]})
assert call(base + "?live=true")["revision"] == 2
assert by(increment["model"]["objects"], "name", "Person") == person
call(base + "?expected=3&publish=true", increment["model"], method="PUT")
plans = generate("analyze", 4, tables)
for p in plans:
    for f in p["columns"]:
        if f["target"]:
            f["enabled"] = True
again = generate("preview", 4, {"plans": plans})
assert not again["preview"]["changes"]
generate("draft", 4, {"plans": plans, "token": again["token"]}, 400)
assert len(call(base + "/history")) == 4
path = base + "/objects/Person"
assert [r["personId"] for r in call(path)["rows"]] == ["P1", "P2", "P3", "P4"]
assert len(call(path + "/links/projects?id=P1")["rows"]) == 2
assert len(call(path + "/links/department?id=P1")["rows"]) == 1
assert len(call(base + "/objects/Department/links/employees?id=D1")["rows"]) == 2
history = call(path + "/links/jobHistory?id=P1")["rows"]
assert {r["$edge"]["id"] for r in history} == {"E1", "E2"}
call(base + "?expected=4&force=true", method="DELETE")
print("PASS generation: 6 tables, 4 types, 5 links, 4 people, 2 projects, 2 jobs, drafts, conflicts, replay and increment")
