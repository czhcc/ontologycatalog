"""Run the six-table semantic wizard using demo/init.sql on a disposable configuration DB."""
import os
from pathlib import Path
from playwright.sync_api import sync_playwright, expect
from semantic import fixture
from ai import url

shots = os.getenv('OC_SHOTS')
with fixture() as (call, token, state, opts), sync_playwright() as pw:
    domain = 'sem-'+token
    b = pw.chromium.launch(executable_path=os.getenv('OC_CHROMIUM') or None, headless=True)
    page = b.new_page(viewport={'width':1600, 'height':1080}, locale='zh-CN', reduced_motion='reduce')
    page.set_default_timeout(8500)
    errors = []
    page.on('pageerror', lambda e: errors.append(str(e)))

    def button(name):
        return page.get_by_role('button', name=name, exact=True).first

    def nav():
        page.locator('nav button').filter(has_text='本体生成').click()

    def snap(name):
        if shots:
            page.mouse.move(1, 1)
            page.locator('.el-message').first.wait_for(state='detached')
            page.wait_for_timeout(500)
            assert page.evaluate('document.documentElement.scrollWidth') <= 1600
            page.screenshot(path=str(Path(shots)/(name+'.png')), full_page=True)

    page.goto(url)
    page.locator('#username').fill(os.getenv('OC_ADMIN_USER','admin'))
    page.locator('#password').fill(os.getenv('OC_ADMIN_PASSWORD','123456'))
    button('登录').click()
    expect(page.locator('.workspace')).to_have_attribute('aria-busy','false')
    button('新建领域').click()
    page.locator('#newName').fill('组织与人员')
    page.locator('#newId').fill(domain)
    button('开始建模').click()
    nav()
    expect(button('语义编译')).to_be_disabled()
    for table in opts['tables']:
        page.locator('.generator tbody tr').filter(has_text=table).first.locator('label').first.click()
    expect(button('分析元数据')).to_be_enabled()
    snap('semantic-tables')
    button('语义编译').click()
    dialog = page.get_by_role('dialog')
    for i, kind in enumerate(['CHAT','EMBEDDING']):
        dialog.locator('.pair .el-select').nth(i).click()
        page.locator('.el-select-dropdown:visible').get_by_text(kind+token, exact=True).click()
    dialog.locator('textarea').fill('人员和联系方式使用同一套人员编号。识别人员所属部门、项目参与关系及任职记录。')
    dialog.get_by_text('只读数据画像', exact=True).click()
    state['delay'] = 0.3
    button('开始编译').click()
    expect(dialog).to_contain_text('提取对象与属性')
    button('后台运行').click()
    page.reload(wait_until='networkidle')
    page.locator('.switcher .el-select').click()
    page.locator('.el-select-dropdown:visible .el-select-dropdown__item').filter(has_text=domain).click()
    nav()
    page.get_by_role('button').filter(has_text='编译任务').first.click()
    expect(dialog).to_contain_text('编译完成', timeout=25000)
    expect(dialog).to_contain_text('6 / 6')
    dialog.locator('summary').first.click()
    expect(dialog).to_contain_text('去重')
    button('载入生成方案').click()
    expect(page.locator('.generator')).to_contain_text('对象与数据源')
    assert page.locator(".mapping input").evaluate_all("nodes => nodes.some(n => n.value === '人员')")
    print('PASS queue, background run, reload, profiles and generated plan')
    snap('semantic-objects')
    button('下一步').click()
    expect(page.locator('.generator')).to_contain_text('按表选择属性')
    button('下一步').click()
    expect(page.locator('.generator')).to_contain_text('样本匹配')
    snap('semantic-relations')
    button('校验并预览').click()
    expect(button('保存生成草稿')).to_be_visible()
    snap('semantic-preview')
    assert call('domains/'+domain)['revision']==1
    button('保存生成草稿').click()
    expect(page.locator('main > header')).to_contain_text('编辑 v2')
    call('domains/'+domain+'?live=true',status=404)
    button('发布').click()
    expect(page.locator('main > header')).to_contain_text('在线 v3')
    assert len(call('domains/'+domain+'/objects/Person')['rows'])==4
    assert not errors, errors
    print('PASS preview, isolated draft, manual publish, query four merged persons')
    b.close()
