"""S5-21. Requires Playwright and an isolated demo instance with published hr and no test sources."""
import os
from pathlib import Path
from playwright.sync_api import sync_playwright, expect

url = os.getenv("OC_TEST_URL", "http://127.0.0.1:8080")
screens = os.getenv("OC_SHOTS")
root = Path(__file__).resolve().parent

with sync_playwright() as pw:
    b = pw.chromium.launch(headless=True, executable_path=os.getenv("OC_CHROMIUM") or None)
    page = b.new_page(viewport={"width": 1520, "height": 940}, locale="zh-CN", reduced_motion="reduce")
    page.set_default_timeout(9500)
    failures = []
    page.on("pageerror", lambda e: failures.append(str(e)))

    def snap(name):
        page.mouse.move(1, 1)
        if screens:
            page.locator(".el-message").first.wait_for(state="detached")
            page.wait_for_timeout(450)
            page.screenshot(path=str(Path(screens) / (name + ".png")), full_page=True)
        print(name)

    def click(name):
        page.get_by_role("button", name=name, exact=True).click()

    def nav(name):
        page.locator("nav button").filter(has_text=name).click()

    def wait(text):
        page.get_by_text(text, exact=False).first.wait_for()

    def select(locator, value):
        locator.click()
        page.locator(".el-select-dropdown:visible .el-select-dropdown__item").filter(has_text=value).first.click()

    def collect(name, kind, file, description):
        nav("知识源管理")
        row = page.locator(".collection tbody tr").filter(has_text=name)
        page.wait_for_load_state("networkidle")
        if row.count():
            raise RuntimeError("已有同名测试来源，请使用独立的演示配置库")
        else:
            click("新建知识源")
            page.locator("#source-name").fill(name)
            dialog = page.get_by_role("dialog")
            select(dialog.locator(".el-select").first, kind)
            select(dialog.locator(".el-select").nth(1), "hr")
            if kind == "PostgreSQL":
                select(dialog.locator(".el-select").nth(2), "default")
            if file:
                page.locator("#source-url").fill("https://example.org/hr")
            page.locator("#source-note").fill(description)
            click("保存知识源")
        row.get_by_role("button", name="同步", exact=True).click()
        if file:
            page.locator('input[type="file"]').set_input_files(str(root / file))
        click("解析并预览")
        wait("导入预览")
        if file == "personnel.md":
            snap("knowledge-import")
        click("开始同步")
        click("确认同步")
        wait("查看片段")
        click("查看片段")
        page.locator(".choices button").first.wait_for()

    try:
        page.goto(url, wait_until="networkidle")
        expect(page.locator("#username")).to_be_visible()
        snap("login")
        page.locator("#username").fill(os.getenv("OC_ADMIN_USER", "admin"))
        page.locator("#password").fill(os.getenv("OC_ADMIN_PASSWORD", "123456"))
        click("登录")
        wait("对象定义")
        assert page.request.get(url + "/api/domains/hr?live=true").ok
        collect("人力资源管理规范", "Markdown", "personnel.md", "人员、任职与项目成员的统计规则")
        collect("人力资源业务术语", "CSV", "glossary.csv", "指标定义、业务同义词与对应数据表")
        collect("业务库字段说明", "PostgreSQL", None, "从 PostgreSQL 采集表和字段注释")
        nav("知识源管理")
        wait("业务库字段说明")
        snap("knowledge-sources")
        nav("同步任务")
        wait("已完成")
        snap("knowledge-runs")
        nav("知识片段")
        page.locator("#query").fill("任职经历")
        click("搜索")
        expect(page.locator(".detail h2")).to_have_text("任职经历统计")
        snap("knowledge-snippets")
        click("晋升为草稿")
        page.locator("#promotion-title").fill("任职经历统计规则")
        snap("knowledge-promote")
        click("生成草稿")
        wait("已生成草稿")
        expect(page.locator(".split article h2")).to_have_text("任职经历统计规则")
        click("编辑知识页")
        click("发布知识页")
        wait("知识页已发布")
        click("晋升来源 (1)")
        wait("晋升时的来源快照")
        page.keyboard.press("Escape")
        nav("统一检索")
        page.locator("#query").fill("任职经历")
        click("搜索")
        wait("任职经历统计规则")
        page.locator(".choices button").filter(has_text="任职经历统计规则").first.click()
        expect(page.locator(".detail h2")).to_have_text("任职经历统计规则")
        snap("unified-search")
        nav("领域关系图")
        page.get_by_text("片段", exact=True).first.click()
        page.locator('[aria-label="片段 任职经历统计"]').first.wait_for()
        snap("knowledge-graph")
        nav("对象类型")
        page.locator(".list button").filter(has_text="人员").first.click()
        page.get_by_role("button", name="hr.people", exact=True).first.click()
        wait("统一检索")
        expect(page.locator(".facets .el-select").last).to_contain_text("hr.people")
        page.locator("#query").fill("任职经历")
        click("搜索")
        page.locator(".choices button").filter(has_text="任职经历统计").first.wait_for()
        nav("源表目录")
        page.locator(".list button").filter(has_text="hr.people").first.click()
        click("关联知识")
        expect(page.locator(".facets .el-select").last).to_contain_text("hr.people")
        page.locator("#query").fill("在岗人员认定")
        click("搜索")
        page.locator(".choices button").filter(has_text="在岗人员认定").first.wait_for()
        page.set_viewport_size({"width": 390, "height": 844})
        click("打开菜单")
        nav("知识片段")
        wait("采集记录")
        click("打开菜单")
        click("退出登录")
        expect(page.locator("#password")).to_be_visible()
        assert page.request.get(url+"/api/domains").status == 401
        assert not failures, failures
        print("PASS S5-21 login, sources, import, sync, promotion, publish, search, graph, related, mobile and logout")
    except Exception:
        print(page.locator("body").inner_text()[:1000], failures)
        snap("browser-error")
        raise
    finally:
        b.close()
