"""Playwright acceptance on a demo instance after multisource.py. Set OC_SHOTS for PNG files."""
from pathlib import Path
import os
import sys
from playwright.sync_api import sync_playwright, expect

url = os.getenv("OC_TEST_URL", "http://127.0.0.1:8080")
shots = os.getenv("OC_SHOTS")
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.getenv("OC_CHROMIUM") or None, headless=True)
    t = browser.new_page(viewport={"width": 1600, "height": 1080}, locale="zh-CN", reduced_motion="reduce")
    t.set_default_timeout(7500)
    errors = []
    t.on("pageerror", lambda e: errors.append(str(e)))

    def click(name):
        t.get_by_role("button", name=name, exact=True).click()

    def nav(name):
        t.locator("nav button").filter(has_text=name).click()

    def pick(locator, text):
        locator.click()
        t.locator(".el-select-dropdown:visible .el-select-dropdown__item").filter(has_text=text).first.click()

    def snap(name):
        t.mouse.move(1, 1)
        t.locator(".el-message").first.wait_for(state="detached")
        t.wait_for_timeout(400)
        assert t.evaluate("document.documentElement.scrollWidth") <= 1600
        if shots:
            t.screenshot(path=str(Path(shots)/(name+".png")), full_page=True)
        print(name, flush=True)

    t.goto(url, wait_until="networkidle")
    t.locator("#username").fill(os.getenv("OC_ADMIN_USER", "admin"))
    t.locator("#password").fill(os.getenv("OC_ADMIN_PASSWORD", "123456"))
    click("登录")
    empty = "--empty" in sys.argv
    if empty:
        t.get_by_role("button", name="新建领域", exact=True).last.click()
        t.locator("#newName").fill("人事管理")
        t.locator("#newId").fill("newdemo")
        click("开始建模")
        click("新增对象")
        t.locator(".stack .grid input").first.fill("员工")
        t.locator(".stack .grid input").nth(1).fill("Worker")
        click("配置数据源")
    else:
        nav("数据源管理")
        t.get_by_text("薪酬中心", exact=True).first.wait_for()
    if not empty:
        snap("data-sources")
    click("新增数据源")
    types = t.locator(".dbform .el-select").first
    types.click()
    dropdown = t.locator(".el-select-dropdown:visible")
    drivers = [
        ("MySQL", "com.mysql.cj.jdbc.Driver", "jdbc:mysql://localhost:3306/business"),
        ("MariaDB", "org.mariadb.jdbc.Driver", "jdbc:mariadb://localhost:3306/business"),
        ("SQL Server", "com.microsoft.sqlserver.jdbc.SQLServerDriver",
         "jdbc:sqlserver://localhost:1433;databaseName=business;encrypt=true"),
        ("Oracle", "oracle.jdbc.OracleDriver", "jdbc:oracle:thin:@//localhost:1521/ORCLPDB1"),
        ("H2 (TCP)", "org.h2.Driver", "jdbc:h2:tcp://localhost:9092/business"),
        ("PostgreSQL", "org.postgresql.Driver", "jdbc:postgresql://localhost:5432/business"),
    ]
    for label, _, _ in drivers:
        option = dropdown.locator(".el-select-dropdown__item").filter(has=t.get_by_text(label, exact=True))
        expect(option.locator("small")).to_have_text("已安装")
    if not empty:
        snap("source-types")
    for index, (label, driver, template) in enumerate(drivers):
        if index:
            types.click()
        dropdown.get_by_text(label, exact=True).click()
        expect(t.get_by_role("textbox", name="JDBC 驱动类")).to_have_value(driver)
        expect(t.get_by_role("textbox", name="JDBC URL")).to_have_value(template)
        expect(t.get_by_role("button", name="测试连接")).to_be_enabled()
    t.get_by_role("textbox", name="JDBC URL").fill("jdbc:postgresql://127.0.0.1:55432/business")
    for hint, value in [("例如 薪酬中心", "人事主数据"), ("例如 payroll", "directory"),
                        ("只读账号", "oc_reader"), ("数据库密码", "demo-read")]:
        t.get_by_placeholder(hint).fill(value)
    click("测试连接")
    t.get_by_text("连接成功").first.wait_for()
    pick(t.locator(".dbform .el-select").last, "hr")
    t.locator(".el-dialog__title:visible").click()
    click("测试连接")
    t.get_by_text("可读 6 张表").first.wait_for()
    if not empty:
        snap("source-editor")
    click("保存数据源")
    row = t.locator(".sources tbody tr").filter(has_text="directory")
    expect(row).to_contain_text("已连接")
    if empty:
        nav("对象类型")
        click("绑定表")
        cells = t.locator(".scroll tbody tr").first.locator(".el-select")
        for i, choice in enumerate(["directory", "hr", "people", "person_id"]):
            pick(cells.nth(i), choice)
        click("检查映射")
        t.get_by_text("检查通过").first.wait_for()
        with t.expect_response(lambda r: r.request.method == "PUT" and "publish=true" in r.url) as resp:
            click("发布")
        assert resp.value.ok, resp.value.text()
        t.get_by_text("在线 v" + str(resp.value.json()["revision"]), exact=True).first.wait_for()
        nav("对象浏览")
        t.get_by_text("P3", exact=True).first.wait_for()
        assert not errors,errors
        print("PASS unconfigured -> create source -> bind key -> publish -> read")
        browser.close()
        sys.exit(0)
    row.get_by_text("删除").click()
    click("确认删除")
    expect(row).to_have_count(0)
    t.locator(".sources tbody tr").filter(has_text="payroll").get_by_text("查看源表").click()
    t.locator(".list button").filter(has_text="payroll:hr.people").click()
    t.get_by_text("每月岗位津贴").first.wait_for()
    snap("source-catalog")
    pick(t.locator("#tools .el-select"), "default")
    expect(t.locator(".list button")).to_have_count(6)
    if "员工中心" not in t.locator(".switcher").inner_text():
        pick(t.locator(".switcher .el-select"), "员工中心")
    nav("对象类型")
    t.locator(".list button").filter(has_text="Person").first.click()
    expect(t.locator(".table-picker")).to_have_count(3)
    snap("multi-mapping")
    nav("对象浏览")
    t.get_by_text("P5", exact=True).first.wait_for()
    expect(t.locator(".results tbody tr")).to_have_count(5)
    snap("multi-people")
    nav("本体生成")
    pick(t.locator(".generator .el-select").first, "payroll")
    expect(t.locator(".generator tbody tr")).to_have_count(3)
    nav("对象类型")
    click("新增对象")
    click("绑定表")
    cells = t.locator(".scroll tbody tr").first.locator(".el-select")
    for i, choice in enumerate(["payroll", "hr", "people", "person_id"]):
        pick(cells.nth(i), choice)
    expect(cells.nth(3)).to_contain_text("person_id")
    pick(cells.first, "default")
    expect(cells.nth(3)).not_to_contain_text("person_id")
    assert not errors, errors
    browser.close()
    print("PASS data source UI, discovery, source switching, generator, key and object mappings")
