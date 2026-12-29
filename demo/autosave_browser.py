"""Run against a disposable instance. No business tables or preloaded domains required."""
import os
from uuid import uuid4
from playwright.sync_api import sync_playwright, expect

url = os.getenv("OC_TEST_URL", "http://127.0.0.1:8080")
code = "draft-" + uuid4().hex[:8]
path = url + "/api/domains/" + code

with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.getenv("OC_CHROMIUM") or None, headless=True)
    t = browser.new_page(viewport={"width": 1600, "height": 1080}, locale="zh-CN", reduced_motion="reduce")
    t.set_default_timeout(8000)
    errors = []
    t.on("pageerror", lambda error: errors.append(str(error)))
    header = t.locator("main > header")
    switcher = t.locator(".switcher .el-select")
    obj = t.get_by_placeholder("例如 人员", exact=True)
    prop = t.locator(".props input[aria-label='属性名称']").first
    link = t.get_by_placeholder("例如 当前部门", exact=True)

    def click(name):
        t.get_by_role("button", name=name, exact=True).first.click()

    def login():
        t.locator("#username").fill(os.getenv("OC_ADMIN_USER", "admin"))
        t.locator("#password").fill(os.getenv("OC_ADMIN_PASSWORD", "123456"))
        click("登录")
        expect(t.locator(".workspace")).to_have_attribute("aria-busy", "false")

    def nav(name):
        t.locator("nav button").filter(has_text=name).click()

    def select(control, label):
        control.click()
        menu = control.locator('[role="combobox"]').get_attribute("aria-controls")
        t.locator("#" + menu + " .el-select-dropdown__item").filter(has_text=label).first.click()
        expect(control.locator('[role="combobox"]')).to_have_attribute("aria-expanded", "false")

    def read(live=False):
        r = t.request.get(path + ("?live=true" if live else ""))
        assert r.ok, r.text()
        return r.json()

    def publish():
        with t.expect_response(lambda r: r.url.startswith(path + "?") and "publish=true" in r.url) as res:
            click("发布")
        assert res.value.ok, res.value.text()
        expect(header).to_contain_text("在线 v" + str(res.value.json()["revision"]))
        return read(True)

    t.goto(url, wait_until="networkidle")
    login()
    click("新建领域")
    t.locator("#newName").fill("草稿回归")
    t.locator("#newId").fill(code)
    click("开始建模")
    expect(header).to_contain_text("编辑 v1")
    click("新增对象")
    obj.fill("员工")
    # An incomplete definition is a valid draft, even after a failed manual publication.
    with t.expect_response(lambda r: "publish=true" in r.url) as invalid:
        click("发布")
    assert not invalid.value.ok
    expect(header).to_contain_text("草稿已保存")
    assert read()["model"]["objects"][0]["label"] == "员工"
    assert not t.request.get(path + "?live=true").ok
    t.get_by_placeholder("例如 Person", exact=True).fill("Employee")
    click("添加属性")
    prop.fill("姓名")
    t.locator(".props input[aria-label='属性编码']").first.fill("name")
    click("新增对象")
    obj.fill("部门")
    t.get_by_placeholder("例如 Person", exact=True).fill("Department")
    nav("关系类型")
    click("新增关系")
    link.fill("所属部门")
    t.get_by_placeholder("例如 department", exact=True).fill("department")
    t.get_by_placeholder("例如 employees", exact=True).fill("employees")
    for i, name in enumerate(["员工 · Employee", "部门 · Department"]):
        select(t.locator(".grid").nth(1).locator(".el-select").nth(i), name)
    expect(header).to_contain_text("草稿已保存")
    draft = read()
    assert not draft["published"] and draft["model"]["links"][0]["to"] == "Department"
    click("保存草稿")
    expect(t.locator(".workspace")).to_have_attribute("aria-busy", "false")
    assert read() == draft
    click("退出登录")
    login()
    select(switcher, code)
    expect(obj).to_have_value("员工")
    expect(prop).to_have_value("姓名")
    nav("关系类型")
    expect(link).to_have_value("所属部门")
    online = publish()
    assert online["model"] == draft["model"]
    print("PASS create, incomplete draft, manual validation, no duplicate save, relogin and publish")

    nav("对象类型")
    obj.fill("职员")
    prop.fill("职员姓名")
    nav("关系类型")
    link.fill("任职部门")
    click("退出登录")
    login()
    select(switcher, code)
    expect(obj).to_have_value("职员")
    expect(prop).to_have_value("职员姓名")
    nav("关系类型")
    expect(link).to_have_value("任职部门")
    assert read(True) == online and not read()["published"]
    link.fill("工作部门")
    click("新建领域")
    t.locator("#newName").fill("切换测试")
    t.locator("#newId").fill("other-" + code)
    click("开始建模")
    expect(switcher).to_contain_text("切换测试")
    select(switcher, code)
    nav("关系类型")
    expect(link).to_have_value("工作部门")
    link.fill("入职部门")
    select(switcher, "other-" + code)
    expect(switcher).to_contain_text("切换测试")
    assert read()["model"]["links"][0]["label"] == "入职部门"
    assert read(True) == online
    print("PASS edits immediately followed by logout, creation and domain switch, live unchanged")

    select(switcher, code)
    # Hold one PUT open while typing into the same editor.
    held = []
    t.route(path + "?*publish=false", lambda route: held.append(route), times=1)
    obj.fill("中间状态")
    expect(header).to_contain_text("正在保存")
    t.wait_for_timeout(200)
    assert len(held) == 1
    obj.fill("最终名称")
    held[0].continue_()
    expect(header).to_contain_text("草稿已保存")
    expect(obj).to_have_value("最终名称")
    assert read()["model"]["objects"][0]["label"] == "最终名称"
    assert read(True) == online
    # Manual publish during a draft PUT waits for its revision and uses the latest edit.
    with t.expect_request(lambda r: r.url.startswith(path + "?") and "publish=false" in r.url):
        t.route(path + "?*publish=false", lambda route: held.append(route), times=1)
        obj.fill("发布前草稿")
    expect(header).to_contain_text("正在保存")
    obj.fill("手动发布名称")
    with t.expect_response(lambda r: r.url.startswith(path + "?") and "publish=true" in r.url) as result:
        click("发布")
        expect(t.locator(".workspace")).to_have_attribute("aria-busy", "true")
        held[1].continue_()
    assert result.value.ok, result.value.text()
    expect(t.locator(".workspace")).to_have_attribute("aria-busy", "false")
    final = read(True)
    assert final["model"]["objects"][0]["label"] == "手动发布名称"
    assert final["model"]["objects"][0]["properties"][0]["label"] == "职员姓名"
    assert final["model"]["links"][0]["label"] == "入职部门"
    print("PASS typing during save, latest changes only go live on manual publication")

    # When the server is unavailable, keep the local change and allow a manual retry.
    t.route(path + "?*publish=false", lambda route: route.fulfill(status=503, json={"message": "暂不可用"}), times=1)
    prop.fill("等待重试")
    expect(header).to_contain_text("保存失败")
    expect(prop).to_have_value("等待重试")
    click("保存草稿")
    expect(header).to_contain_text("草稿已保存")
    assert read()["model"]["objects"][0]["properties"][0]["label"] == "等待重试"
    assert read(True) == final
    print("PASS transient draft failure, preserved input and manual retry")

    # A real competing writer wins. Never retry with its revision or drop the local edit.
    current = read()
    remote = current["model"]
    remote["objects"][0]["label"] = "其他用户"
    res = t.request.put(path + "?expected=" + str(current["revision"]) + "&publish=false",
                        headers={"X-OC-Request": "1"}, data=remote)
    assert res.ok, res.text()
    obj.fill("冲突待处理")
    expect(header).to_contain_text("保存失败")
    click("退出登录")
    click("取消")
    expect(obj).to_have_value("冲突待处理")
    assert read()["model"] == remote
    assert read(True)["revision"] == final["revision"]
    assert not errors, errors
    print("PASS conflict preserves both drafts, cancelled logout retains editor")
    browser.close()
