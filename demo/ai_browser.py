"""Stage 7 browser acceptance. Run on a disposable instance configured with demo/init.sql."""
import os
from pathlib import Path
from uuid import uuid4
from playwright.sync_api import sync_playwright, expect
from ai import provider, url, tables

shots = os.getenv("OC_SHOTS")
suffix = uuid4().hex[:7]
code = "staff-" + suffix
path = url + "/api/domains/" + code
name = "组织建模测试" + suffix
with provider() as server, sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.getenv("OC_CHROMIUM") or None, headless=True)
    t = browser.new_page(viewport={"width": 1600, "height": 1080}, locale="zh-CN", reduced_motion="reduce")
    t.set_default_timeout(9000)
    errors = []
    t.on("pageerror", lambda e: errors.append(str(e)))

    def click(label, parent=t):
        parent.get_by_role("button", name=label, exact=True).first.click()

    def nav(label):
        t.locator("nav button").filter(has_text=label).click()

    def snap(filename):
        if shots:
            t.mouse.move(1, 1)
            t.locator(".el-message").first.wait_for(state="detached")
            t.wait_for_timeout(500)
            assert t.evaluate("document.documentElement.scrollWidth") <= 1600
            t.screenshot(path=str(Path(shots) / (filename + ".png")), full_page=True)

    t.goto(url)
    t.locator("#username").fill(os.getenv("OC_ADMIN_USER", "admin"))
    t.locator("#password").fill(os.getenv("OC_ADMIN_PASSWORD", "123456"))
    click("登录")
    expect(t.locator(".workspace")).to_have_attribute("aria-busy", "false")
    click("新建领域")
    t.locator("#newName").fill("组织与人员")
    t.locator("#newId").fill(code)
    click("开始建模")
    expect(t.locator("main > header")).to_contain_text("编辑 v1")
    nav("模型管理")
    click("新增模型")
    t.get_by_placeholder("例如 本地千问").fill(name)
    t.get_by_placeholder("服务商提供的模型 ID").fill("test-chat")
    t.get_by_placeholder("https://api.example.com/v1").fill(server["base"])
    t.get_by_placeholder("请输入 API Key").fill(server["key"])
    t.get_by_text("设为默认模型", exact=True).click()
    click("保存模型")
    card = t.locator(".profiles article").filter(has_text=name)
    expect(card).to_contain_text("默认")
    click("编辑", card)
    expect(t.get_by_placeholder("留空保留原密钥")).to_have_value("")
    click("取消")
    click("测试连接", card)
    expect(card).to_contain_text("连接成功")
    print("PASS create, edit, hidden key and test connection")
    click("新增模型")
    dialog = t.get_by_role("dialog")
    dialog.get_by_text("向量模型", exact=True).click()
    vector_name = "向量回归" + suffix
    dialog.get_by_placeholder("例如 中文向量模型").fill(vector_name)
    dialog.get_by_placeholder("服务商提供的模型 ID").fill("test-vector")
    dialog.get_by_placeholder("https://api.example.com/v1").fill(server["base"])
    dialog.get_by_placeholder("请输入 API Key").fill(server["key"])
    dialog.get_by_placeholder("自动检测").fill("3")
    dialog.get_by_text("设为默认模型", exact=True).click()
    snap("embedding-config")
    click("保存模型", dialog)
    embedding = t.locator(".profiles article").filter(has_text=vector_name)
    expect(embedding).to_contain_text("默认")
    expect(card).to_contain_text("默认")
    server["vector"] = [0.5, 0.5]
    click("测试连接", embedding)
    expect(t.locator(".el-alert:visible")).to_contain_text("期望 3 维，实际 2 维")
    del server["vector"]
    click("测试连接", embedding)
    expect(embedding.locator(".ok")).to_contain_text("3 维")
    snap("model-management")
    t.get_by_text("全部类型", exact=True).click()
    t.locator(".el-select-dropdown:visible").get_by_text("向量模型", exact=True).click()
    expect(card).to_have_count(0)
    expect(embedding).to_have_count(1)
    nav("智能建模")
    expect(t.locator(".setup .el-select")).to_contain_text(name)
    t.locator(".setup .el-select").click()
    choices = t.locator(".el-select-dropdown:visible")
    expect(choices).to_contain_text(name)
    expect(choices).not_to_contain_text(vector_name)
    t.keyboard.press("Escape")
    print("PASS embedding configuration, dimensions, independent defaults and chat isolation")
    t.locator(".setup textarea").fill("建立员工与部门两个对象。按人员编号合并人员主表和联系方式表，映射姓名、邮箱、部门编号，再通过部门编号建立员工到部门的所属关系。")
    for table in tables:
        t.locator(".choice").filter(has_text=table).locator("label").click()
    expect(t.locator(".sources")).to_contain_text("已选 3 / 20")
    snap("ai-modeling")
    click("生成并保存草稿")
    expect(t.locator(".ai")).to_contain_text("草稿已保存 · v2")
    expect(t.locator("#scene")).to_be_visible()
    expect(t.locator(".inspector")).to_contain_text("所属部门")
    snap("ai-draft")
    assert t.request.get(path).json()["revision"] == 2
    assert not t.request.get(path+"?live=true").ok
    click("查看对象与映射")
    expect(t.locator(".props")).to_contain_text("full_name")
    t.reload(wait_until="networkidle")
    t.locator(".switcher .el-select").click()
    t.locator(".el-select-dropdown:visible .el-select-dropdown__item").filter(has_text=code).click()
    expect(t.locator("main > header")).to_contain_text("编辑 v2")
    expect(t.locator("main > header")).to_contain_text("未发布")
    click("发布")
    expect(t.locator("main > header")).to_contain_text("在线 v3")
    nav("对象浏览")
    expect(t.locator(".results")).to_contain_text("张三")
    click("所属部门")
    expect(t.locator(".results")).to_contain_text("研发部")
    print("PASS AI modelling, diagram, draft after reload, manual publication and live JDBC traversal")
    nav("模型管理")
    click("停用", card)
    click("确认停用")
    expect(card).to_contain_text("已停用")
    click("删除", card)
    click("确认删除")
    expect(card).to_have_count(0)
    click("删除", embedding)
    click("确认删除")
    expect(embedding).to_have_count(0)
    assert not errors, errors
    browser.close()
    print("PASS disable and delete")
