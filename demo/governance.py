"""Stage 6 integration checks. Only run on a disposable demo database with published hr."""
import asyncio
import json
import os
from uuid import uuid4

import httpx
from mcp import ClientSession
from mcp.client.streamable_http import streamablehttp_client

url = os.environ.get("OC_TEST_URL", "http://127.0.0.1:8080") + "/api"
g = "/governance"
hr = "/domains/hr"
rpc = "/mcp/ontology"
prefix = "s6" + uuid4().hex[:7]
secret = uuid4().hex
admin_name = os.getenv("OC_ADMIN_USER", "admin")


def session():
    return httpx.Client(trust_env=False, headers={"X-OC-Request": "1"}, timeout=45)


def call(client, path, data=None, method=None, status=200):
    res = client.request(method or ("GET" if data is None else "POST"), url + path, json=data)
    assert res.status_code == status, (path, res.status_code, res.text[:200])
    return res.json() if res.content and status == 200 else None


def login(name, password=secret):
    c = session()
    assert call(c, "/session", dict(username=name, password=password))["username"] == name
    return c


def user(name, role, enabled=True, password=secret):
    call(admin, g+"/users", dict(username=name, displayName=name, role=role,
                                 enabled=enabled, password=password))


def token(name):
    return call(admin, g+"/tokens", dict(username=name, name="验收", days=1))


def bearer(t):
    return httpx.Client(trust_env=False, headers={"Authorization": "Bearer "+t["token"]}, timeout=45)


def message(method, **params):
    return dict(jsonrpc="2.0", id=42, method=method, params=params)


def tool(client, name, fail=False, **args):
    name = "ontology_"+name
    result = call(client, rpc, message("tools/call", name=name, arguments=args))
    if fail:
        assert result.get("error") or result["result"]["isError"], result
        return
    assert "result" in result and not result["result"]["isError"], (name, result)
    return result["result"]["structuredContent"]


def grant(name, level, assets, tools):
    call(admin, g+"/grants/"+name, dict(domains={"hr": level}, assets=assets, tools=tools), "PUT")


def ok(i, note=""):
    print(f"PASS S6-{i:02}", note, flush=True)


admin = login(admin_name, os.environ.get("OC_ADMIN_PASSWORD", "123456"))
assert call(admin, "/session")["admin"]
ok(1)
agent, editor, viewer, curator = [prefix+k for k in ("bot", "writer", "reader", "review")]
user(editor, "EDITOR")
stale = login(editor)
call(stale, g+"/password", dict(current=secret, password=secret+"X"))
call(stale, "/domains", status=401)
stale = login(editor, secret+"X")
user(editor, "EDITOR", False, "")
call(stale, "/domains", status=401)
call(session(), "/session", dict(username=editor, password=secret+"X"), status=401)
user(editor, "EDITOR")
writer = login(editor)
user(viewer, "VIEWER")
user(agent, "AGENT")
user(curator, "CURATOR")
ok(2)
old = token(agent)
assert call(bearer(old), rpc, message("tools/list"))["result"]["tools"] == []
call(admin, g+"/tokens/"+old["id"], method="DELETE")
call(bearer(old), rpc, message("ping"), status=401)
call(admin, g+"/tokens", dict(username=agent, name="invalid", days=0), status=400)
key = token(agent)
bot = bearer(key)
call(bot, "/domains", status=401)
ok(3, "issuance and revocation; expiry also checked with a backdated DB fixture")
all_tools = [t["name"] for t in call(admin, rpc, message("tools/list"))["result"]["tools"]]
assert len(all_tools) == 9
grant(editor, 2, ["hr"], all_tools)
grant(agent, 2, ["hr"], all_tools)
grant(curator, 3, ["hr"], all_tools)
grant(viewer, 4, ["hr.people"], ["ontology_search", "ontology_get_asset_info", "ontology_query_objects"])
reader, reviewer = login(viewer), login(curator)
call(admin, "/domains/"+prefix+"?expected=0&publish=true", dict(domain=prefix,objects=[],links=[]),"PUT")
assert [d["domain"] for d in call(reader, "/domains")] == ["hr"]
call(reader, "/domains/"+prefix, status=403)
manager = prefix+"manager"
user(manager, "DOMAIN_MANAGER")
grant(manager, 4, ["hr"], [])
managed = login(manager)
assert any(x["username"]==viewer for x in call(managed,g+"/members/hr"))
call(managed,g+"/members/"+prefix,status=403)
call(managed,g+"/members/hr",dict(username=viewer,level=3),"PUT",403)
call(managed,g+"/members/hr",dict(username=viewer,level=0),"PUT")
assert call(reader,"/domains")==[]
call(managed,g+"/members/hr",dict(username=viewer,level=1),"PUT")
assert len(call(reader,"/domains"))==1
call(managed,g+"/grants/"+viewer,status=403)
user(manager,"DOMAIN_MANAGER",False,"")
ok(4)
page = dict(title="测试规则"+prefix, notes=dict(body="核算口径",refs=[
    dict(category="RELATED_ASSETS",table="hr.people"),dict(category="SOURCE",table="hr.contact")]))
pid = call(writer, hr+"/pages?expected=0", page, "PUT")["page"]["id"]
history = hr+"/pages/"+pid+"/history"
assert call(reviewer,history)[0]["page"]["id"] == pid
call(reader,history,status=403)
assert pid not in str(call(reader,hr+"/pages"))
assert not tool(bot,"search",search_query=page["title"])["results"]
ok(5)
call(reader,hr+"?expected=3",call(admin,hr)["model"],"PUT",403)
call(writer,hr+"/pages?expected=1&publish=true",dict(page,id=pid),"PUT",403)
call(reader,g+"/users",status=403)
call(reader,"/knowledge/sources",status=403)
ok(6)
call(admin,hr+"/pages?expected=1&publish=true",dict(page,id=pid),"PUT")
assert "hr.contact" not in str(call(reader,hr+"/pages?live=true"))
assert "hr.contact" not in str(tool(reader,"get_asset_info",asset_type="knowledge_page",asset_id=pid))
src=call(admin,"/knowledge/sources",dict(name=prefix,kind="API",domain="hr",enabled=True))
source="/knowledge/sources/"+src["id"]
run=source+"/runs/"+str(call(admin,source+"/runs?expected=1",{})["runId"])
call(admin,run+"/merge",[dict(externalId="1",title=prefix,body="restricted",tables=["hr.people","hr.contact"])])
call(admin,run+"/finish",{})
assert any(r["kind"]=="snippet" for r in tool(bot,"search",search_query=prefix)["results"])
assert not any(r["kind"]=="snippet" for r in tool(reader,"search",search_query=prefix)["results"])
ok(7)
assert "hr.contact" not in str(call(reader,hr))
assert "hr.contact" not in str(call(reader,hr+"/search?q=hr.contact"))
assert "full_name" in str(call(reader,hr+"/search?q=full_name"))
assert "hr.contact" not in str(call(reader,"/assets"))
call(reader,hr+"/export.ttl",status=403)
call(reader,hr+"/objects/Person",status=403)
call(reader,hr+"/objects/Person/links/projects?id=P1",status=403)
tool(reader,"query_objects",True,domain="hr",object_type="Person")
assert not call(reader,"/knowledge/search",method="GET")["partial"]
ok(8)
assert call(bot,rpc,message("initialize",protocolVersion="2025-06-18"))["result"]["protocolVersion"]=="2025-06-18"
call(bot,rpc,dict(jsonrpc="2.0",method="notifications/initialized"),status=202)
assert call(bot,rpc,message("ping"))["result"]=={}
ok(9)


async def sdk():
    async with streamablehttp_client(url+rpc, headers={"Authorization":"Bearer "+key["token"]},
                                     terminate_on_close=False, httpx_client_factory=lambda **kw: httpx.AsyncClient(trust_env=False, **kw)) as (read,write,_):
        async with ClientSession(read,write) as client:
            await client.initialize()
            tools=(await client.list_tools()).tools
            assert {t.name for t in tools}==set(all_tools)
            assert all(t.inputSchema["type"]=="object" for t in tools)
            result=await client.call_tool("ontology_list_domains",{})
            assert not result.isError and "domains/hr" in result.content[0].text


asyncio.run(sdk())
ok(10)
first=tool(admin,"list_domains",page_size=1)
second=tool(admin,"list_domains",page_size=1,page_token=first["next_page_token"])
assert first["domains"] != second["domains"]
assert [x["domain"] for x in tool(bot,"list_domains")["domains"]]==["hr"]
ok(11)
hit=tool(bot,"search",search_query=prefix)["results"]
assert hit[0]["kind"]=="page" and hit[0]["rank"]==1 and hit[1]["kind"]=="snippet"
ok(12)
assert "hr" in tool(bot,"get_asset_info",asset_type="catalog",asset_id="business")["children"]
assert "hr.people" in tool(bot,"get_asset_info",asset_type="schema",asset_id="hr")["children"]
assert "full_name" in str(tool(bot,"get_asset_info",asset_type="table",asset_id="hr.people")["columns"])
assert tool(bot,"get_asset_info",asset_type="knowledge_page",asset_id=pid)["body"]=="核算口径"
ok(13)
args=dict(domain="hr",title="项目核算"+prefix,content="初稿",request_id=str(uuid4()),linked_assets=[dict(asset_type="table",asset_id="hr.people")])
draft=tool(bot,"create_page",**args)
assert draft["state"]=="DRAFT" and draft==tool(bot,"create_page",**args)
tool(bot,"create_page",True,**dict(args,content="different"))
did=draft["name"].split("/")[-1]
assert did not in str(call(reader,hr+"/pages"))
ok(14)
feedback=dict(user_question="如何核算在岗人数？",search_query="在岗人员",outcome="ANSWERED",
              citations=[dict(kind="page",id=pid,rank=1)],feedback=[dict(kind="page",id=pid,rating="positive",reason="已核对统计口径")])
assert tool(bot,"submit_feedback",**feedback)["accepted"]
assert call(admin,g+"/logs/feedback")[0]["actor"]==agent
ok(15)
tool(bot,"get_object",True,invalid=1)
tool(bot,"unknown",True)
tool(reader,"list_domains",True)
call(bearer(dict(token="invalid")),rpc,message("tools/list"),status=401)
assert call(bot,rpc,message("bad"))["error"]["code"]==-32601
ok(16)
person=dict(domain="hr",object_type="Person")
o=tool(bot,"get_object_type",**person)
assert len(o["object"]["sources"])==2 and len(o["relationships"])>=3
ok(17)
rows=tool(bot,"query_objects",**person,filters=[dict(property="deptId",operator="EQ",value="D1")],limit=1,offset=1)["rows"]
assert len(rows)==1 and rows[0]["personId"]=="P3"
ok(18)
assert tool(bot,"get_object",**person,object_id="P1")["rows"][0]["email"]=="zhang@example.org"
ok(19)
for t,k,rel,count in [("Person","P1","department",1),("Department","D1","employees",2),
                      ("Person","P1","projects",2),("Project","J2","members",2),
                      ("Person","P1","jobHistory",2),("Department","D1","previousEmployees",2)]:
    assert len(tool(bot,"get_related_objects",object_type=t,domain="hr",object_id=k,relationship=rel)["rows"])==count
ok(20)
grant(agent,2,["hr.people","hr.contact","hr.projects","hr.departments"],all_tools)
tool(bot,"get_related_objects",True,**person,object_id="P1",relationship="projects")
tool(bot,"get_related_objects",True,**person,object_id="P1",relationship="jobHistory")
grant(agent,2,["hr"],all_tools)
assert o["revision"]==call(admin,hr+"?live=true")["revision"]
model = dict(domain=prefix,objects=[dict(name="Asset",label="Published")],links=[])
call(admin,"/domains/"+prefix+"?expected=1&publish=true",model,"PUT")
model["objects"][0]["label"]="Unreleased"
call(admin,"/domains/"+prefix+"?expected=2",model,"PUT")
isolated=tool(admin,"get_object_type",domain=prefix,object_type="Asset")
assert isolated["revision"]==2 and isolated["object"]["label"]=="Published"
tool(bot,"get_object_type",True,domain=prefix,object_type="Asset")

ok(21)
for q in ["在岗人员","active","hr.people","full_name"]:
    assert tool(bot,"search",search_query=q)["results"],q
ok(22)
call(admin,source+"?expected=1",method="DELETE")
call(admin,hr+"/pages/"+pid+"?expected=2",method="DELETE")
call(admin,"/domains/"+prefix+"?expected=3&force=true",method="DELETE")
review="/reviews/"+did
def decision(c,action,revision,comment=""):
    call(c,review,dict(domain="hr",action=action,revision=revision,comment=comment))
bot_session=login(agent)
decision(bot_session,"SUBMITTED",1)
decision(reviewer,"RETURNED",1,"补充去重方式")
e=call(bot_session,hr+"/pages/"+did+"/history")[0]["page"]
e["notes"]["body"]="按人员编号去重"
call(bot_session,hr+"/pages?expected=1",e,"PUT")
decision(bot_session,"SUBMITTED",2)
decision(reviewer,"PUBLISHED",2,"已复核")
assert did in str(call(reader,hr+"/pages?live=true"))
tool(bot,"create_page",True,**args)
ok(24)
logs=[call(admin,g+"/logs/"+name) for name in ("feedback","audit","calls")]
assert all(logs) and key["token"] not in str(logs) and secret not in str(logs)
assert any(x["outcome"]=="DENIED" for x in logs[2])
ok(25)
call(admin,g+"/tokens/"+key["id"],method="DELETE")
call(admin,hr+"/pages/"+did+"?expected=3",method="DELETE")
for n,r in [(editor,"EDITOR"),(viewer,"VIEWER"),(agent,"AGENT"),(curator,"CURATOR")]:
    user(n,r,False,"")
print("PASS cleanup")
