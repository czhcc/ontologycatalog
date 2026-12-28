"""Run once per isolated demo database. Requires the published hr example and Playwright."""
from pathlib import Path
import os
from uuid import uuid4
from playwright.sync_api import sync_playwright, expect

url = os.environ.get("OC_TEST_URL", "http://127.0.0.1:8080")
shots = os.environ.get("OC_SHOTS")
headers = {"X-OC-Request": "1"}
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.getenv("OC_CHROMIUM"), headless=True,
                                 args=["--disable-dev-shm-usage"])
    t = browser.new_page(viewport={"width":1520,"height":1000}, locale="zh-CN", reduced_motion="reduce")
    t.set_default_timeout(8500)
    failures = []
    t.on("pageerror", lambda e: failures.append(str(e)))

    def snap(name):
        t.mouse.move(1, 1)
        t.locator(".el-message").first.wait_for(state="detached")
        t.wait_for_timeout(350)
        assert t.evaluate("document.documentElement.scrollWidth") <= 1520
        if shots:
            t.screenshot(path=str(Path(shots)/(name+".png")), full_page=True)
        print(name, flush=True)

    def click(name):
        t.get_by_role("button", name=name, exact=True).click()

    def wait(label):
        t.get_by_text(label, exact=False).first.wait_for()

    def nav(name):
        t.locator("nav button").filter(has_text=name).click()

    def post(path, data, method="POST"):
        r=t.request.fetch(url+"/api"+path, method=method, data=data, headers=headers)
        assert r.ok, (path, r.status)
        return r.json() if r.body() else None

    def pick(selector,name):
        selector.click()
        t.locator(".el-select-dropdown:visible .el-select-dropdown__item").filter(has_text=name).first.click()

    def rpc(tool, args):
        res=post("/mcp/ontology",dict(jsonrpc="2.0",id=1,method="tools/call",params=dict(name=tool,arguments=args)))
        assert not res["result"]["isError"],res
        return res["result"]["structuredContent"]

    t.goto(url,wait_until="networkidle")
    t.locator("#username").fill(os.getenv("OC_ADMIN_USER","admin"))
    t.locator("#password").fill(os.getenv("OC_ADMIN_PASSWORD","123456"))
    click("登录")
    wait("对象定义")
    assert t.request.get(url+"/api/domains/hr?live=true").ok
    team=[("hr.assistant","人事知识助手","AGENT"),("data.reviewer","知识审核员","CURATOR"),
          ("catalog.writer","业务知识编辑","EDITOR"),("analyst","数据分析员","VIEWER")]
    existing={u["username"] for u in t.request.get(url+"/api/governance/users").json()}
    assert not existing.intersection(x[0] for x in team), "Use a fresh demo database"
    password=uuid4().hex
    for name,display,role in team[:3]:
        post("/governance/users",dict(username=name,displayName=display,role=role,password=password,enabled=True))
    tools=post("/mcp/ontology",dict(jsonrpc="2.0",id=3,method="tools/list",params={}))["result"]["tools"]
    post("/governance/grants/hr.assistant",dict(domains={"hr":2},assets=["hr.people","hr.contact","hr.employment","hr.departments"],
         tools=[i["name"] for i in tools if i["name"]!="ontology_get_related_objects"]),"PUT")
    nav("用户管理")
    click("新增用户")
    t.get_by_placeholder("登录账号").fill("analyst")
    t.get_by_placeholder("用户或服务名称").fill("数据分析员")
    t.get_by_placeholder("至少 8 位").fill(password)
    click("保存用户")
    wait("数据分析员")
    snap("users")
    t.locator("tbody tr").filter(has_text="hr.assistant").get_by_text("配置权限").click()
    wait("MCP 工具授权")
    expect(t.locator(".gov")).to_contain_text("8 / 9")
    snap("permissions")
    click("保存权限")
    wait("授权已保存")
    nav("MCP 服务")
    wait("工具目录")
    expect(t.locator(".tile6")).to_have_count(9)
    snap("mcp-service")
    t.get_by_text("参数规范",exact=True).first.click()
    wait("search_query")
    t.keyboard.press("Escape")
    nav("工具测试")
    pick(t.locator(".gov .el-select").first,"人事知识助手")
    t.get_by_label("search_query",exact=True).fill("在岗人员")
    click("执行调用")
    wait("调用成功")
    wait("在岗人员统计口径")
    snap("mcp-test")
    nav("API Token")
    click("生成 Token")
    t.get_by_placeholder("例如：人事知识助手").fill("本地集成测试")
    click("生成")
    wait("仅显示一次")
    click("已保存")
    click("撤销")
    click("撤销 Token")
    wait("已撤销")
    snap("tokens")
    rules=rpc("ontology_search",dict(search_query="在岗人员"))["results"]
    rpc("ontology_submit_feedback",dict(user_question="在岗人数如何统计？",search_query="在岗人员",
        outcome="ANSWERED",citations=[dict(id=rules[0]["id"],rank=1,kind="page")],
        feedback=[dict(id=rules[0]["id"],kind="page",rating="positive",reason="明确了去重规则")]))
    for name in ("Person","Department","Project"):
        rpc("ontology_get_object_type",dict(domain="hr",object_type=name))
    nav("知识反馈")
    wait("在岗人数如何统计")
    snap("feedback")
    nav("调用日志")
    wait("ontology_get_object_type")
    snap("mcp-log")
    nav("审计日志")
    wait("POST /api")
    snap("audit")
    click("退出登录")
    t.locator("#username").fill("hr.assistant")
    t.locator("#password").fill(password)
    click("登录")
    wait("正式知识优先")
    assert not t.locator("nav button").filter(has_text="权限配置").count()
    nav("领域关系图")
    t.locator('[aria-label="对象 人员"]').wait_for()
    assert not t.locator(".export").count()
    assert t.request.get(url+"/api/governance/users").status==403
    draft=rpc("ontology_create_page",dict(domain="hr",title="跨部门任职人数统计规则",
        content="按人员编号去重。跨部门任职的员工在各部门分别计入一次，统计公司总人数时仅计入一次。",
        request_id=str(uuid4())))
    nav("知识审核")
    wait("跨部门任职人数统计规则")
    click("提交审核")
    wait("待审核")
    click("退出登录")
    t.locator("#username").fill(os.getenv("OC_ADMIN_USER","admin"))
    t.locator("#password").fill(os.getenv("OC_ADMIN_PASSWORD","123456"))
    click("登录")
    wait("对象定义")
    nav("知识审核")
    wait("审核通过并发布")
    t.get_by_placeholder("退回时请说明需要修改的内容").fill("已核对人员与任职经历的映射，统计口径一致。")
    snap("reviews")
    click("审核通过并发布")
    click("确认发布")
    wait("已发布")
    assert draft["name"].split("/")[-1] in t.request.get(url+"/api/domains/hr/pages?live=true").text()
    assert not failures, failures
    print("PASS S6-28 governance browser")
    browser.close()
