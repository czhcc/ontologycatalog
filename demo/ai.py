"""Stage 7 API checks on a disposable instance with demo/init.sql. No external model required."""
import json
import os
import threading
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from uuid import uuid4
import httpx

url = os.getenv("OC_TEST_URL", "http://127.0.0.1:8080")
tables = ["hr.people", "hr.contact", "hr.departments"]
proposal = {
    "objects": [
        dict(name="Person", label="员工", key="personId", title="name",
             sources=[dict(table="hr.people", column="person_id"), dict(table="hr.contact", column="user_id")],
             properties=[dict(name="name", label="姓名", table="hr.people", column="full_name"),
                         dict(name="email", label="邮箱", type="STRING", table="hr.contact", column="email"),
                         dict(name="deptId", label="部门编号", table="hr.people", column="dept_id")]),
        dict(name="Department", label="部门", key="code", title="title",
             sources=[dict(table="hr.departments", column="code")],
             properties=[dict(name="title", label="部门名称", table="hr.departments", column="title")])
    ],
    "links": [dict(name="department", inverse="employees", label="所属部门", method="FOREIGN_KEY",
                   **{"from": "Person"}, to="Department", foreignProperty="deptId", cardinality="MANY_TO_ONE")]
}


@contextmanager
def provider():
    """OpenAI compatible fixture, with controllable output and a barrier for racing edits."""
    calls = []
    state = dict(calls=calls, output=proposal, key=uuid4().hex)

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            data = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            if self.path == "/v1/embeddings":
                assert self.headers["Authorization"] == "Bearer " + state["key"]
                assert data == dict(model="test-vector", input="向量模型连接测试", encoding_format="float")
                body = json.dumps({"data": [{"embedding": state.get("vector", [0.5, -0.25, 0.0])}]}).encode()
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.end_headers()
                self.wfile.write(body)
                return
            assert self.path == "/v1/chat/completions"
            assert self.headers["Authorization"] == "Bearer " + state["key"]
            assert not data["stream"] and data["model"] == "test-chat"
            user = data["messages"][1]["content"]
            calls.append(user)
            if "block" in state:
                state["block"].set()
                assert state["release"].wait(15)
            output = state["output"]
            if output is None:
                self.send_error(503, state["key"])
                return
            content = "OK" if user == "ping" else output if isinstance(output, str) else json.dumps(output)
            body = json.dumps({"choices": [{"message": {"content": content}}]}).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(body)

    with ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
        state["base"] = "http://127.0.0.1:%d/v1" % server.server_port
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield state
        finally:
            server.shutdown()
            thread.join()


def login(name, password):
    client = httpx.Client(base_url=url + "/api/", trust_env=False, timeout=30, headers={"X-OC-Request": "1"})
    client.post("session", json=dict(username=name, password=password)).raise_for_status()
    return client


def run(state):
    token = uuid4().hex[:9]
    admin = login(os.getenv("OC_ADMIN_USER", "admin"), os.getenv("OC_ADMIN_PASSWORD", "123456"))

    def call(path, data=None, status=200, method=None, client=admin):
        r = client.request(method or ("GET" if data is None else "POST"), path, json=data)
        assert state["key"] not in r.text and "encryptedKey" not in r.text and "apiKey" not in r.text
        assert r.status_code == status, (path, r.status_code, r.text[:200])
        return r.json() if r.content else None

    domain = "test-" + token
    path = "domains/" + domain
    generation = path + "/generation/ai-draft?expected="
    base = call(path+"?expected=0&publish=true", dict(domain=domain, subtitle="组织架构", objects=[], links=[]), method="PUT")
    config = dict(name="test-"+token, modelName="test-chat", apiKey=state["key"], enabled=True,
                  baseUrl=state["base"], preferred=True)
    for invalid in ["file:///test", state["base"]+"/chat/completions", "https://host?key=x"]:
        call("models", dict(config, baseUrl=invalid), 400)
    profile = call("models", config, 201)
    call("models", config, 400)
    target = "models/" + profile["id"]
    assert profile["preferred"]
    assert call(target+"/test", {})["elapsedMs"] >= 0
    changed = dict(config, name="rename-"+token, expectedVersion=profile["version"], apiKey="")
    call(target, dict(changed, baseUrl="https://example.invalid/v1"), 400)
    off = call(target, dict(changed, enabled=False, preferred=False))
    call(target, changed, 409)
    call(target+"/test", {}, 400)
    query = dict(modelId=profile["id"], tables=tables, instruction="合并员工来源，发现所属部门关系")
    call(generation+"1", query, 400)
    profile = call(target, dict(changed, expectedVersion=off["version"]))
    call(target+"/test", {})
    assert len([m for m in call("models") if m["preferred"] and m["modelType"] == "CHAT"]) == 1
    print("PASS model CRUD, URL checks, encrypted key reuse, default, disable and version control")
    username, password = "u"+token, uuid4().hex
    call("governance/users", dict(username=username, displayName=username, enabled=True, password=password, role="VIEWER"))
    viewer = login(username, password)
    call("models", status=403, client=viewer)
    call(generation+"1", query, 403, client=viewer)
    call(generation+"1", dict(query, modelVersion=off["version"]), 409)
    call(generation+"1", dict(query, tables=["hr.not_here"]), 400)
    call(generation+"1", dict(query, tables=[], instruction=""), 400)
    assert state["calls"] == ["ping", "ping"]
    assert profile["modelType"] == "CHAT" and profile["dimensions"] is None
    vector = dict(config, name="embedding-"+token, modelType="EMBEDDING", modelName="test-vector")
    call("models", dict(vector, dimensions=-1), 400)
    call("models", dict(vector, baseUrl=state["base"]+"/embeddings"), 400)
    call("models", dict(vector, modelType="CHAT", dimensions=3), 400)
    embedding = call("models", vector, 201)
    ep = "models/"+embedding["id"]
    assert call(ep+"/test", {})["dimensions"] == 3
    call(ep+"/test", {}, 403, client=viewer)
    call(generation+"1", dict(query, modelId=embedding["id"]), 400)
    assert state["calls"] == ["ping", "ping"]
    edit = dict(vector, apiKey="", expectedVersion=embedding["version"], dimensions=512)
    call(ep, dict(edit, modelType="CHAT", dimensions=None), 400)
    mismatch = call(ep, edit)
    assert "实际 3 维" in call(ep+"/test", {}, 502)["message"]
    changed_vector = call(ep, dict(edit, expectedVersion=mismatch["version"], dimensions=3))
    assert call(ep+"/test", {})["dimensions"] == 3
    for invalid in [[], None, [0, "bad", 1]]:
        state["vector"] = invalid
        call(ep+"/test", {}, 502)
    other = call("models", dict(vector, name="other-"+token), 201)
    defaults = [m for m in call("models") if m["preferred"]]
    assert len(defaults)==2 and {m["id"] for m in defaults} == {profile["id"],other["id"]}
    call(ep+"/delete", dict(expectedVersion=changed_vector["version"]), 409)
    for m in call("models"):
        if m["id"] in (embedding["id"],other["id"]):
            call("models/"+m["id"]+"/delete", dict(expectedVersion=m["version"]))
    assert call(path) == base
    print("PASS embeddings, vector validation, defaults per type, permissions and chat isolation")
    print("PASS permission checks and preflight validation before any metadata leaves the server")
    for bad, status in [(None, 502), ("invalid", 502), (dict(proposal, publish=True), 502),
                        (dict(objects=[], links=[]), 400), (dict(objects=[], links=proposal["links"]), 400)]:
        state["output"] = bad
        call(generation+"1", query, status)
        assert call(path) == base
    state["output"] = proposal
    call(generation+"1", dict(query, tables=tables[:1]), 400)
    assert call(path) == base
    print("PASS provider failure, malformed JSON, unknown fields, no-op, bad endpoints and unselected tables")
    result = call(generation+"1", query)
    payload = json.loads(state["calls"][-1])
    assert sorted(t["table"] for t in payload["tables"]) == sorted(tables)
    assert all(t["comment"] is None for t in payload["tables"])
    assert all(s not in state["calls"][-1] for s in ("张三", "example.org", state["key"], "人事系统登记的姓名"))
    saved = result["snapshot"]
    assert not saved["published"] and saved["revision"] == 2 and saved == call(path)
    assert call(path+"?live=true") == base
    assert len(saved["model"]["objects"][0]["sources"]) == 2
    assert saved["model"]["links"][0]["foreignProperty"] == "deptId"
    call(generation+"2", dict(query, includeComments=True), 400)
    assert "人事系统登记的姓名" in state["calls"][-1]
    assert call(path) == saved
    print("PASS metadata scope, comment opt-in, multi-table mapping, inferred relationship, draft isolation and no duplicates")
    online = call(path+"?expected=2&publish=true", saved["model"], method="PUT")
    assert online["published"]
    people = call(path+"/objects/Person")
    assert "张三" in str(people) and "new@example.org" in str(people)
    assert "研发部" in str(call(path+"/objects/Person/links/department?id=P1"))
    print("PASS manual publication, multi-table object and relationship query")
    state.update(block=threading.Event(), release=threading.Event(),
                 output=dict(objects=[dict(name="Item", label="物品", properties=[])], links=[]))
    from concurrent.futures import ThreadPoolExecutor
    with ThreadPoolExecutor() as pool:
        request = pool.submit(call, generation+"3", dict(query, tables=[]), 409)
        assert state["block"].wait(8)
        manual = call(path+"?expected=3&publish=false", dict(online["model"], subtitle="人工修改"), method="PUT")
        state["release"].set()
        request.result()
    assert call(path) == manual and call(path+"?live=true") == online
    call(target+"/delete", dict(expectedVersion=profile["version"]))
    assert not any(p["id"] == profile["id"] for p in call("models"))
    print("PASS concurrent manual edit wins, no partial write or unintended publication")


if __name__ == "__main__":
    with provider() as state:
        run(state)
