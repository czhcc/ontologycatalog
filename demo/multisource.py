"""Use only on a disposable demo instance after init.sql and payroll.sql."""
from contextlib import closing
import json
import os
from pathlib import Path
from uuid import uuid4
import httpx

url = os.getenv("OC_TEST_URL", "http://127.0.0.1:8080") + "/api"
api = "/data-sources"
domain = "staff"
base = "/domains/" + domain
obj = base + "/objects/Person"
pay = "payroll:hr.people"
db = dict(code="payroll", name="薪酬中心", databaseType="POSTGRESQL", driverClassName="org.postgresql.Driver",
          jdbcUrl="jdbc:postgresql://127.0.0.1:55432/payroll", username="oc_reader", password="demo-read",
          schemas=["hr"], poolSize=3, enabled=True, revision=0)


def session(name, password):
    c = httpx.Client(trust_env=False, headers={"X-OC-Request": "1"}, timeout=40)
    assert c.post(url + "/session", json=dict(username=name, password=password)).is_success
    return c


def call(path, body=None, method=None, status=200, client=None):
    res = (client or admin).request(method or ("GET" if body is None else "POST"), url + path, json=body)
    assert db["password"] not in res.text and "encrypted_password" not in res.text
    assert res.status_code == status, (path, res.status_code, res.text[:200])
    if res.content:
        return res.json()


def model():
    m = json.loads((Path(__file__).resolve().parents[1] / "fronted/src/example.json").read_text())
    m.update(domain=domain, subtitle="员工中心", description="按人员编号组合人事与薪酬信息")
    p = m["objects"][0]
    p["sources"].append(dict(table=pay, column="person_id"))
    p["properties"] += [
        dict(name="grade", label="薪级", type="STRING", table=pay, column="grade"),
        dict(name="allowance", label="岗位津贴", type="DECIMAL", table=pay, column="allowance")]
    m["links"][1]["table"] = "payroll:hr.members"
    return m


def check(note):
    print("PASS", note, flush=True)


def exercise():
    assert "hr.people" in {f["table"] for f in call("/tables")}
    assert "hr" in call(api+"/test", dict(db, schemas=[]))["schemas"]
    for invalid in (dict(jdbcUrl="jdbc:postgresql://localhost:0/business"), dict(databaseType="H2"),
                    dict(jdbcUrl="jdbc:postgresql://localhost/business?password=bad"),
                    dict(jdbcUrl="jdbc:postgresql://127.0.0.1:55432/does_not_exist"), dict(schemas=["no_usage"]), dict(code="default")):
        call(api+"/test", dict(db, **invalid), status=400)
    check("connection test, driver, schema and address checks")
    call(api, db)
    call(api, db, status=409)
    record = next(s for s in call(api) if s["config"]["code"] == "payroll")
    x = record["config"]
    assert record["tables"] == 3 and "password" not in x and x["revision"] == 1
    call(api+"/test", dict(x, jdbcUrl="jdbc:postgresql://127.0.0.1:55432/business"), status=400)
    call(api+"/payroll", dict(x, poolSize=4), "PUT")
    call(api+"/payroll", x, "PUT", 409)
    call(api, dict(db, code="temporary", jdbcUrl="jdbc:postgresql://127.0.0.1:55432/business"))
    assert len(call("/generation/tables?source=temporary")) == 6
    call(api+"/temporary?expected=1", method="DELETE")
    # Referenced only from an unpublished draft, without ACL, tags or live links.
    call(api, dict(db, code="draftpay"))
    draft_model = json.loads(json.dumps(model()).replace("payroll:", "draftpay:"))
    draft_model.update(domain="unpublishedstaff")
    call("/domains/unpublishedstaff?expected=0", draft_model, "PUT")
    assert "历史" in call(api+"/draftpay?expected=1", method="DELETE", status=400)["message"]
    call("/domains/unpublishedstaff?expected=1&force=true", method="DELETE")
    call(api+"/draftpay?expected=1", method="DELETE")
    check("create, redact, keep password, edit, stale revision, concurrent pools and delete")
    tables = call("/generation/tables?source=payroll")
    assert len(tables) == 3 and all(t["table"].startswith("payroll:") for t in tables)
    people = next(t for t in tables if t["table"] == pay)
    assert people["foreignKeys"][0]["target"] == "payroll:hr.bands"
    assert people["indexes"][0]["primaryKey"] and people["columns"][0]["key"]
    assert {pay, "hr.people"} <= {t["table"] for t in call("/assets")}
    wizard = "/domains/paymodel/generation/"
    plans = call(wizard+"analyze?expected=0", [pay, "payroll:hr.bands"])
    assert len(plans) == 2
    draft = call(wizard+"preview?expected=0", dict(plans=plans))
    assert pay in json.dumps(draft) and draft["token"]
    check("namespaced metadata, constraints, FK and generation preview")
    m = model()
    bad = model()
    bad["objects"][0]["sources"][-1]["column"] = "grade"
    call("/validate", bad, status=400)
    call(base+"?publish=true&expected=0", m, "PUT")
    rows = call(obj)["rows"]
    assert [p["personId"] for p in rows] == ["P1", "P2", "P3", "P4", "P5"]
    assert rows[0]["name"] == "张三" and rows[0]["allowance"] == 900
    assert rows[2]["allowance"] is None and rows[4]["name"] is None
    assert call(obj+"?property=grade&value=G1&offset=1&limit=1")["rows"] == rows[4:]
    check("outer merge, key validation, null fill, filter and paging")
    for t, link, key, size in [("Person", "department", "P1", 1), ("Department", "employees", "D1", 2),
                                ("Person", "projects", "P1", 1), ("Project", "members", "J1", 1),
                                ("Person", "jobHistory", "P1", 2), ("Department", "previousEmployees", "D1", 2)]:
        result = call(base+"/objects/"+t+"/links/"+link+"?id="+key)["rows"]
        assert len(result) == size, (link, result)
        if size == 2 and link != "employees":
            assert result[0]["$edge"]["job"] == "工程师"
    check("forward and reverse FK, deduplicated join table and object-backed edges")
    knowledge = "/knowledge/sources"
    source = call(knowledge, dict(name="薪酬库注释", kind="POSTGRES_METADATA", enabled=True,
                                  dataSource="payroll", domain=domain))
    path = knowledge+"/"+source["id"]
    notes = call(path+"/preview", [])
    assert len(notes) == 3 and all(i["tables"] == [pay] for i in notes)
    run = path+"/runs/"+str(call(path+"/runs?expected=1", {})["runId"])
    call(run+"/merge", notes)
    finished = call(run+"/finish", {})
    assert finished["state"] == "FINISHED" and finished["created"] == 3
    run = path+"/runs/"+str(call(path+"/runs?expected=1", {})["runId"])
    wrong = dict(notes[0], externalId="wrong", tables=["hr.people"])
    assert "FAILED" in json.dumps(call(run+"/merge", [wrong]))
    assert call(run+"/finish", {})["state"] == "FAILED"
    check("selective comment collection and sync")
    name, password = "reader"+uuid4().hex[:6], uuid4().hex
    call("/governance/users", dict(username=name, displayName=name, role="VIEWER", enabled=True, password=password))
    for assets, can_read in [(["hr"], False), (["hr","payroll:hr.people"], True),
                             (["default:*","payroll:hr"], True), (["default:*","payroll:*"], True)]:
        call("/governance/grants/"+name, dict(domains={domain:1}, assets=assets,
             tools=["ontology_query_objects"]), "PUT")
        with closing(session(name, password)) as reader:
            call(api, status=403, client=reader)
            assert (pay in {f["table"] for f in call("/tables", client=reader)}) == can_read
            call(obj, status=200 if can_read else 403, client=reader)
            if "payroll:hr.people" in assets:
                call(obj+"/links/projects?id=P1", status=403, client=reader)
            hits = call("/knowledge/search?source="+source["id"]+"&q=薪酬", client=reader)["items"]
            assert bool(hits) == can_read
            args = dict(domain=domain, object_type="Person", filters=[
                dict(property="grade", operator="EQ", value="G2"),
                dict(property="deptId", operator="EQ", value="D1")])
            rpc = call("/mcp/ontology", dict(jsonrpc="2.0", id=1, method="tools/call",
                       params=dict(name="ontology_query_objects", arguments=args)), client=reader)
            if can_read:
                assert rpc["result"]["structuredContent"]["rows"] == rows[:1]
            else:
                assert rpc.get("error") or rpc["result"]["isError"]
    check("source/schema/table grants, denied join, search, MCP filter intersection and denial")
    call(api+"/payroll?expected=2", method="DELETE", status=400)
    call(api+"/payroll", dict(x, enabled=False, revision=2), "PUT")
    call(obj, status=400)
    call(path+"/preview", [], status=400)
    call(path+"/runs?expected=1", {}, status=400)
    assert pay not in {f["table"] for f in call("/tables")}
    assert len(call("/domains/hr/objects/Person")["rows"]) == 4
    call(api+"/payroll", dict(x, enabled=True, revision=3), "PUT")
    assert call(obj)["rows"] == rows
    check("reference protection, disabled source isolation, legacy model and reactivation")


if __name__ == "__main__":
    admin = session(os.getenv("OC_ADMIN_USER", "admin"), os.getenv("OC_ADMIN_PASSWORD", "123456"))
    exercise()
