"""Integration tests for a running local instance. No business database required."""
import json
import os
from copy import deepcopy
from urllib import request, error, parse
from uuid import uuid4

client = request.build_opener(request.ProxyHandler({}))
root = os.getenv("OC_TEST_URL", "http://127.0.0.1:8080") + "/api/domains/"
name = "verify-" + uuid4().hex[:10]
other = name + "-ref"


def call(path, data=None, status=200, method=None):
    req = request.Request(root + path, method=method or ("GET" if data is None else "PUT"),
                          headers={"Content-Type": "application/json"},
                          data=None if data is None else json.dumps(data).encode())
    try:
        res = client.open(req, timeout=20)
    except error.HTTPError as e:
        res = e
    with res:
        body = res.read().decode()
        assert res.status == status, (res.status, path, body[:500])
        return body if "turtle" in res.headers["Content-Type"] else json.loads(body)


def publish(m, rev, status=200):
    return call(m["domain"] + "?expected=%s&publish=true" % rev, m, status)


m = {"domain": name, "tagKey": name, "iconName": "book", "iconColor": "#227744",
     "objects": [{"name": "Person", "label": "人员", "properties": [
         {"name": "name", "label": "姓名", "type": "STRING"}]},
         {"name": "Staff", "label": "员工"}],
     "links": [{"name": "manager", "label": "上级", "inverse": "reports",
                "from": "Staff", "to": "Person", "cardinality": "MANY_TO_ONE"}]}
m = publish(m, 0)["model"]
person, staff = m["objects"]
person_id = person["id"]
old_prop = person["properties"][0]["id"]
staff["notes"] = {"refs": [{"category": "CHILD_OF", "target": person_id}]}
m["links"][0]["notes"] = {"axioms": "# test"}
publish(m, 1)
call(name + "/objects/Person", status=400)
cycle = deepcopy(m)
cycle["objects"][0]["notes"] = {"refs": [{"category": "CHILD_OF", "target": staff["id"]}]}
publish(cycle, 2, 400)
assert call(name)["revision"] == 2
page = {"title": "员工口径", "notes": {"body": "## 在岗\nstatus active", "owner": "curator",
        "synonyms": [" staffers ", "staffers"], "refs": [
            {"category": "SOURCE", "url": "https://example.org/hr"},
            {"category": "RELATED_ASSETS", "target": staff["id"]}]}}
pages = name + "/pages"
page = call(pages + "?expected=0", page)["page"]
assert not call(pages + "?live=true")
call(pages + "?expected=1&publish=true", page)
call(pages + "?expected=1", page, 409)
assert call(name + "/search?q=staffers")[0]["id"] == page["id"]
page["title"] = "新口径"
call(pages + "?expected=2", page)
person["name"] = "Individual"
person["properties"][0]["name"] = "fullName"
m["links"][0]["to"] = "Individual"
m["links"][0]["name"] = "ledBy"
updated = publish(m, 2)["model"]
assert updated["objects"][0]["id"] == person_id
assert updated["objects"][0]["properties"][0]["id"] == old_prop
assert updated["links"][0]["id"] == m["links"][0]["id"]
assert call(pages + "?live=true")[0]["page"]["title"] == "员工口径"
assert call(pages)[0]["page"]["title"] == "新口径"
ttl = call(name + "/export.ttl")
assert "rdfs:subClassOf" in ttl and "员工口径" in ttl and "新口径" not in ttl
bad = {"domain": other, "objects": [person], "links": []}
publish(bad, 0, 400)
external = {"domain": other, "objects": [{"name": "External", "label": "外部", "notes": {
    "refs": [{"category": "EQUIVALENT_TO", "target": person_id}]}}], "links": []}
publish(external, 0)
call(pages + "/" + page["id"] + "?expected=3", method="DELETE")
call(name + "?expected=3&force=true", status=400, method="DELETE")
publish({"domain": name, "objects": [], "links": []}, 3, 400)
assert call(name)["revision"] == 3
call(other + "?expected=1&force=true", method="DELETE")
call(name + "?expected=3&force=true", method="DELETE")
call(name, status=404)
print("PASS logical model, stable IDs, graph constraints, pages, cross-domain deletion and rollback")
