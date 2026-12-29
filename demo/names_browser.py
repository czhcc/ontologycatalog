"""Run on a disposable demo instance with published hr and demo/init.sql."""
import json
import os
from pathlib import Path
from uuid import uuid4
from playwright.sync_api import sync_playwright, expect

url = os.getenv("OC_TEST_URL", "http://127.0.0.1:8080")
shots = os.getenv("OC_SHOTS")
code = "staff-" + uuid4().hex[:8]
example = json.loads((Path(__file__).resolve().parents[1] / "fronted/src/example.json").read_text())

with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.getenv("OC_CHROMIUM") or None, headless=True)
    t = browser.new_page(viewport={"width": 1600, "height": 1080}, locale="zh-CN", reduced_motion="reduce")
    t.set_default_timeout(8000)
    errors = []
    t.on("pageerror", lambda error: errors.append(str(error)))

    def click(name):
        t.get_by_role("button", name=name, exact=True).first.click()

    def nav(name):
        t.locator("nav button").filter(has_text=name).click()

    def snap(name):
        if not shots:
            return
        t.mouse.move(1, 1)
        t.locator(".el-message").first.wait_for(state="detached")
        t.wait_for_timeout(400)
        assert t.evaluate("document.documentElement.scrollWidth") <= 1600
        t.screenshot(path=str(Path(shots) / (name + ".png")), full_page=True)

    def publish():
        with t.expect_response(lambda r: r.request.method == "PUT" and "/domains/" + code + "?" in r.url and "publish=true" in r.url) as resp:
            click("发布")
        assert resp.value.ok, resp.value.text()
        expect(t.locator("main > header")).to_contain_text("在线 v" + str(resp.value.json()["revision"]))
        return t.request.get(url + "/api/domains/" + code + "?live=true").json()["model"]

    def login():
        t.locator("#username").fill(os.getenv("OC_ADMIN_USER", "admin"))
        t.locator("#password").fill(os.getenv("OC_ADMIN_PASSWORD", "123456"))
        click("登录")
        expect(t.locator(".workspace")).to_have_attribute("aria-busy", "false")

    t.goto(url, wait_until="networkidle")
    login()
    switcher = t.locator(".switcher .el-select")
    if "人力资源" not in switcher.inner_text():
        switcher.click()
        t.locator(".el-select-dropdown:visible .el-select-dropdown__item").filter(has_text="人力资源").first.click()
    expect(switcher).to_contain_text("人力资源")
    nav("领域设置")
    expect(t.locator("#subtitle")).to_have_value("人力资源")
    snap("domain-settings")
    nav("对象类型")
    expect(t.locator(".props")).to_contain_text("属性编码")
    snap("object-mapping")
    nav("关系类型")
    t.locator(".list button").filter(has_text="jobHistory").click()
    expect(t.locator(".grid").nth(1)).to_contain_text("人员")
    snap("link-mapping")
    nav("对象浏览")
    results = t.locator(".results")
    expect(results.locator("tbody tr")).to_have_count(4)
    expect(results).to_contain_text("姓名")
    snap("people")
    click("任职经历")
    expect(results.locator("tbody tr")).to_have_count(2)
    snap("job-history")
    nav("领域关系图")
    click("对象视角")
    expect(t.locator(".focus-title")).to_contain_text("人员")
    snap("domain-graph")
    click("新建领域")
    t.locator("#newId").fill("staff")
    click("开始建模")
    expect(t.get_by_text("请填写领域名称", exact=True)).to_be_visible()
    t.locator("#newName").fill("员工中心")
    t.locator("#newId").fill("员工")
    click("开始建模")
    expect(t.locator(".el-message").filter(has_text="编码须以")).to_be_visible()
    t.locator("#newId").fill("hr")
    click("开始建模")
    expect(t.get_by_text("领域编码已存在", exact=True)).to_be_visible()
    t.locator("#newId").fill("staff")
    t.locator("#newDescription").fill("管理员工、部门、项目和任职关系。")
    snap("domain-create")
    t.locator("#newId").fill(code)
    # A rejected creation must not replace the current editor or clear the form.
    path = url + "/api/domains/" + code
    t.route(path + "?*", lambda route: route.fulfill(status=409, json={"message": "创建冲突"}), times=1)
    click("开始建模")
    expect(t.get_by_text("创建冲突", exact=True)).to_be_visible()
    expect(t.locator("#newName")).to_have_value("员工中心")
    expect(t.locator("#newId")).to_have_value(code)
    expect(switcher).to_contain_text("人力资源")
    click("开始建模")
    expect(switcher).to_contain_text("员工中心")
    expect(t.locator("main > header")).to_contain_text("草稿已保存")
    saved = t.request.get(path).json()
    assert saved["revision"] == 1 and not saved["published"]
    assert saved["model"]["objects"] == [] and saved["model"]["links"] == []
    # No explicit Save or Publish between creation and logout.
    click("退出登录")
    login()
    switcher.click()
    option = t.locator(".el-select-dropdown:visible .el-select-dropdown__item").filter(has_text=code)
    expect(option).to_have_count(1)
    option.click()
    expect(switcher).to_contain_text("员工中心")
    expect(t.locator("main > header")).to_contain_text("编辑 v1")
    print("PASS initial draft survives logout, relogin and domain selection")
    click("模型 JSON")
    editor = t.locator(".el-dialog textarea:visible")
    model = json.loads(editor.input_value())
    assert model["domain"] == code and model["subtitle"] == "员工中心" and model["description"].startswith("管理")
    model.update(objects=example["objects"], links=example["links"])
    editor.fill(json.dumps(model, ensure_ascii=False))
    click("应用到编辑区")
    before = publish()
    nav("领域设置")
    t.locator("#subtitle").fill("员工管理")
    nav("对象类型")
    t.get_by_placeholder("例如 人员", exact=True).fill("员工")
    t.locator(".props input[aria-label='属性名称']").first.fill("员工姓名")
    nav("关系类型")
    t.get_by_placeholder("例如 当前部门", exact=True).fill("所属部门")
    expect(t.locator("main > header")).to_contain_text("草稿已保存")
    assert t.request.get(path + "?live=true").json()["model"] == before
    nav("对象浏览")
    expect(results.locator("tbody tr")).to_have_count(4)
    expect(results).to_contain_text("姓名")
    expect(results).not_to_contain_text("员工姓名")
    nav("对象类型")
    snap("draft-autosave")
    after = publish()
    assert after["domain"] == code and after["subtitle"] == "员工管理"
    assert after["description"] == before["description"]
    for entry, previous in zip(after["objects"] + after["links"], before["objects"] + before["links"], strict=True):
        for attr in ["name", "id", "key", "title", "from", "to", "inverse", "foreignProperty", "sources"]:
            assert entry.get(attr) == previous.get(attr)
        for prop, old in zip(entry.get("properties", []), previous.get("properties", []), strict=True):
            for attr in ["name", "id", "table", "column"]:
                assert prop[attr] == old[attr]
    expect(switcher).to_contain_text("员工管理")
    nav("对象浏览")
    expect(results).to_contain_text("员工姓名")
    t.locator(".filters .el-select").click()
    t.locator(".el-select-dropdown:visible .el-select-dropdown__item").filter(has_text="员工姓名").click()
    t.locator(".filters .el-input input").fill("张三")
    click("查询")
    expect(results.locator("tbody tr")).to_have_count(1)
    click("所属部门")
    expect(results).to_contain_text("研发部")
    click("所属部门（反向）")
    expect(results.locator("tbody tr")).to_have_count(2)
    expect(results).to_contain_text("张三")
    # Legacy API clients may omit subtitle. Supply the display name later in settings.
    legacy = "legacy-" + uuid4().hex[:8]
    response = t.request.put(url + "/api/domains/" + legacy + "?expected=0&publish=true",
                             headers={"X-OC-Request": "1"},
                             data={"domain": legacy, "objects": example["objects"], "links": example["links"]})
    assert response.ok, response.text()
    t.reload(wait_until="networkidle")
    switcher.click()
    t.locator(".el-select-dropdown:visible").get_by_text(legacy, exact=True).click()
    nav("领域设置")
    expect(t.locator("#subtitle")).to_have_value("")
    t.locator("#subtitle").fill("历史档案")
    with t.expect_response(lambda r: r.request.method == "PUT" and "publish=true" in r.url) as resp:
        click("发布")
    assert resp.value.ok, resp.value.text()
    expect(t.locator("main > header")).to_contain_text("在线 v" + str(resp.value.json()["revision"]))
    t.reload(wait_until="networkidle")
    switcher.click()
    expect(t.locator(".el-select-dropdown:visible .el-select-dropdown__item").filter(has_text=legacy)).to_contain_text("历史档案")
    assert t.request.get(url + "/api/domains/" + legacy + "?live=true").json()["model"]["subtitle"] == "历史档案"
    assert not errors, errors
    print("PASS Chinese names, code validation, stable IDs, mapped filters and both relationship directions")
    browser.close()
