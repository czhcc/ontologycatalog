"""Exercise candidate limits on a disposable demo instance with published hr and default cap."""
import os
import time
from uuid import uuid4
import httpx

api = os.getenv("OC_TEST_URL", "http://127.0.0.1:8080") + "/api"
client = httpx.Client(base_url=api, trust_env=False, headers={"X-OC-Request": "1"}, timeout=90)
client.post("/session", json={"username": os.getenv("OC_ADMIN_USER", "admin"),
                              "password": os.getenv("OC_ADMIN_PASSWORD", "123456")}).raise_for_status()
test = "limit" + uuid4().hex
source = client.post("/knowledge/sources", json=dict(name=test, kind="API", domain="hr",
                                                     enabled=True)).raise_for_status().json()
path = "/knowledge/sources/" + source["id"]
try:
    run = client.post(path + "/runs?expected=1", json={}).raise_for_status().json()
    base = path + "/runs/" + str(run["runId"])
    for batch in range(25):
        items = [dict(externalId=str(i), title=f"{test} {i}", body="人员数量统计规则")
                 for i in range(batch * 100, (batch + 1) * 100)]
        client.post(base + "/merge", json=items).raise_for_status()
    assert client.post(base + "/finish", json={}).raise_for_status().json()["created"] == 2500
    def search(offset):
        start = time.perf_counter()
        data = client.get("/knowledge/search", params=dict(q=test, limit=20, offset=offset,
                          source=source["id"])).raise_for_status().json()
        print("search ms", round((time.perf_counter()-start)*1000))
        assert data["partial"] and data["total"] == 2000 and len(data["items"]) == 20
        return [item["id"] for item in data["items"]]
    page = search(0)
    assert page == search(0) and set(page).isdisjoint(search(20))
    response = client.post("/mcp/ontology", json=dict(jsonrpc="2.0", id=1, method="tools/call",
        params=dict(name="ontology_search", arguments=dict(search_query=test)))).raise_for_status()
    result = response.json()["result"]["structuredContent"]
    assert result["partial"] and len(result["results"]) == 5
    print("PASS S6-23")
finally:
    client.delete(path + "?expected=1").raise_for_status()
