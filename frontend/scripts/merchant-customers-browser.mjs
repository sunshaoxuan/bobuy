import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, writeFile } from 'node:fs/promises';
import { chromium } from '@playwright/test';

const base = 'http://127.0.0.1:5187';
const listOnly = process.argv.includes('--list-only');
const output = listOnly ? '../docs/reports/evidence/merchant-customers-compact' : '../docs/reports/evidence/merchant-customer-management';
await mkdir(output, { recursive: true });
const browser = await chromium.launch({ executablePath: process.env.CHROMIUM || '/usr/bin/chromium' });
const sample = {
  id: '434d5a55-b424-4eec-a56b-e17c375d3992', profileNumber: 'C000126', alias: '小林',
  phone: '+81 000 000 0126', addresses: ['樱花町 1-2-3 · 入口处', '青空路 6 号 · 前台'],
  socials: [{ platform: 'LINE', handle: 'sora_demo' }, { platform: 'WeChat', handle: '小林' }]
};
const accounts = [
  { customerId: 701, name: '小林', emailVerified: true, merchantApproved: true },
  { customerId: 702, name: 'Alex Chen', emailVerified: false, merchantApproved: false }
];
const profiles = [
  { ...sample, id: 'demo-123', profileNumber: 'C000123', alias: '阿橙', phone: null, socials: [],
    addresses: ['東京都杉並区高円寺南 2-3-1'] },
  { ...sample, id: 'demo-124', profileNumber: 'C000124', accountId: 703,
    addresses: ['横浜市西区みなとみらい 3-2'], phone: null, socials: [] },
  { ...sample, id: 'demo-125', profileNumber: 'C000125', alias: 'Mika Tanaka', socials: [],
    addresses: ['東京都世田谷区桜新町一丁目 12 番 3 号 サンプルガーデンレジデンス南館 1508 号室 正面玄関右側の管理人室で受け取りをお願いします'] },
  sample
];
const report = { chromium: browser.version(), assets: {}, measurements: [], errors: [] };
const capture = async (width, locale) => {
  const desktop = width > 767;
  const pictures = locale === 'zh-CN' && [390, 1024, 1280].includes(width);
  const page = await browser.newPage({ viewport: { width, height: desktop ? 800 : 844 }, reducedMotion: 'reduce', hasTouch: listOnly && !desktop });
  page.setDefaultTimeout(12000);
  page.on('pageerror', error => report.errors.push(error.message));
  if (width === 1280) page.on('response', async response => {
    const path = new URL(response.url()).pathname;
    if (/\/(MerchantCustomers\.tsx|MerchantDraftPanel\.tsx|merchant-customers\.css|merchant\.css|api\.ts)$/.test(path)) {
      report.assets[path] = createHash('sha256').update(await response.body()).digest('hex');
    }
  });
  await page.addInitScript(locale => {
    localStorage.setItem('bobbuy_test_role', 'AGENT');
    localStorage.setItem('bobbuy_test_user', 'Demo Shop');
    localStorage.setItem('bobbuy_locale', locale);
  }, locale);
  let rows = listOnly ? profiles : pictures ? [] : [sample];
  const links = [];
  await page.route('**/*', route => {
    const req = route.request();
    const url = new URL(req.url());
    if (url.origin !== base) return route.abort();
    if (!url.pathname.startsWith('/api/')) return route.continue();
    const ok = data => route.fulfill({ json: { status: 'success', data } });
    if (url.pathname === '/api/merchant/customers') return ok(listOnly
      ? [...accounts, { ...accounts[0], customerId: 703 }] : accounts);
    if (url.pathname.startsWith('/api/merchant/customer-profiles')) {
      if (req.method() === 'GET') return ok(rows);
      const body = req.postDataJSON();
      if (listOnly) {
        links.push([req.method(), url.pathname, body]);
        return ok({ ...sample, accountId: body.accountId });
      }
      if (req.method() === 'PUT') assert.equal(url.pathname, '/api/merchant/customer-profiles/' + rows[0].id);
      rows = [{ id: rows[0]?.id, ...body, profileNumber: sample.profileNumber }];
      return ok(rows[0]);
    }
    return ok([]);
  });
  const root = page.locator('.merchant-customers');
  const button = name => root.getByRole('button', { name });
  async function record(state, screenshot = pictures) {
    await page.evaluate(() => document.fonts.ready);
    await page.waitForTimeout(280);
    const result = await page.evaluate(checkList => {
      const area = document.querySelector('.merchant-customers') || document.querySelector('.draft-customer');
      const nodes = [...area.querySelectorAll('button, input.ant-input, .ant-select-selector')];
      const bad = [];
      const styles = {};
      for (const node of nodes) {
        const css = getComputedStyle(node);
        const rect = node.getBoundingClientRect();
        const icon = node.matches('.customer-icon');
        const kind = icon ? 'icon' : node.matches('button') ? (node.matches('.ant-btn-primary') ? 'primary' : 'secondary') : node.tagName;
        if (node.matches(':focus-visible')) styles.focus = { border: css.borderColor, outline: css.outline };
        styles[kind] ??= Object.fromEntries(['width','height','min-width','min-height','border-radius','border-color',
          'border-width','background-color','box-shadow'].map(key => [key, css.getPropertyValue(key)]));
        const size = icon && innerWidth > 767 ? 32 : 44;
        if (rect.height < size || rect.width < size || rect.left < 0 || rect.right > innerWidth + 1 ||
            (icon ? rect.width !== size || rect.height !== size || css.borderRadius !== '50%' || css.boxShadow !== 'none'
              : css.borderRadius !== '8px'))
          bad.push([node.id || node.innerText, rect.width, rect.height, css.borderRadius]);
      }
      for (const node of area.querySelectorAll('h1,h2,h3,p,button:not(.customer-icon),label,.customer-detail,.customer-actions:not(.customer-tools *),.ant-select-selection-item')) {
        if (node.scrollWidth > node.clientWidth + 1 && node.clientWidth) bad.push(node.innerText);
      }
      const table = area.querySelector('.customer-table');
      const geometry = {};
      if (checkList && table) {
        const desktop = innerWidth > 767;
        const entries = { table, header: table.querySelector('thead'), row: table.querySelector('tbody tr'),
          avatar: table.querySelector('.customer-avatar'), card: table.querySelector('tbody'),
          account: area.querySelector('.customer-accounts li'), cell: table.querySelector('td') };
        for (const [name, node] of Object.entries(entries)) {
          if (!node) continue;
          const css = getComputedStyle(node);
          styles[name] = Object.fromEntries(['width','height','min-width','min-height','border-radius','border-color',
            'border-width','background-color','box-shadow'].map(key => [key, css.getPropertyValue(key)]));
        }
        const heights = [...table.tBodies].map(body => body.rows[0].getBoundingClientRect().height);
        geometry.heights = heights;
        geometry.tableHeight = table.getBoundingClientRect().height;
        geometry.sidebar = document.querySelector('.merchant-sidebar').getBoundingClientRect().width;
        if (styles.avatar.width !== '40px' || styles.avatar.height !== '40px' || styles.avatar['border-radius'] !== '50%')
          bad.push('avatar');
        const frame = desktop ? styles.table : styles.card;
        if (frame['background-color'] !== 'rgb(255, 255, 255)' || frame['box-shadow'] !== 'none' ||
            frame['border-radius'] !== (desktop ? '18px' : '16px')) bad.push('frame');
        if (desktop && !table.querySelector('.is-expanded,.customer-link') &&
            (heights.some(h => h < 60 || h > 68) || geometry.tableHeight > 310 || geometry.sidebar !== 232)) bad.push(geometry);
        for (const el of table.querySelectorAll('th,td,.customer-identity,.is-expanded .customer-preview')) {
          if (el.scrollWidth > el.clientWidth + 1 || el.scrollHeight > el.clientHeight + 1) bad.push(el.innerText);
        }
        for (const btn of table.querySelectorAll('.customer-icon')) {
          const rect = btn.getBoundingClientRect();
          const row = btn.closest('tr').getBoundingClientRect();
          const tools = btn.closest('td').getBoundingClientRect();
          // Measure the transparent hit area against the cell, not the icon's own scrollWidth.
          const pad = -parseFloat(getComputedStyle(btn, '::after').left) || 0;
          const next = btn.nextElementSibling?.getBoundingClientRect();
          if (rect.left - pad < tools.left || rect.right + pad > tools.right || rect.top - pad < row.top ||
              rect.bottom + pad > row.bottom || (next && rect.right + 2 * pad > next.left))
            bad.push(btn.ariaLabel);
        }
      }
      return { geometry, pageWidth: document.documentElement.scrollWidth, controls: nodes.length, styles, bad };
    }, listOnly);
    report.measurements.push({ locale, width, state, ...result });
    if (result.bad.length || result.pageWidth > width) report.errors.push({ locale, width, state, bad: result.bad, pageWidth: result.pageWidth });
    if (screenshot) {
      await page.evaluate(() => scrollTo(0, 0));
      await page.screenshot({ path: output + '/' + state + '-' + width + '.png', fullPage: !listOnly || !desktop, animations: 'disabled' });
    }
    console.log(locale, width, state, result.pageWidth, result.bad);
  }
  await page.goto(base + '/admin/customers');
  await root.getByText('Alex Chen').waitFor();
  if (listOnly) {
    const row = text => root.locator('tbody').filter({ hasText: text });
    const target = row(sample.addresses[0]);
    const toggle = target.locator('button[aria-expanded]');
    const activate = locator => desktop ? locator.press('Enter') : locator.tap();
    assert.equal(await root.locator('tbody').count(), profiles.length);
    await record('list', pictures || width === 768);
    await activate(toggle);
    await target.getByText(sample.addresses[1]).waitFor();
    await target.getByText('WeChat · 小林').waitFor();
    await page.mouse.move(0, 0);
    await page.evaluate(() => document.activeElement.blur());
    await record('expanded');
    await activate(toggle);
    assert.equal(await target.getByText(sample.addresses[1]).count(), 0);
    const long = row('Mika Tanaka');
    const address = long.locator('.customer-address .customer-preview');
    const longToggle = long.locator('button[aria-expanded]');
    if (await address.evaluate(el => el.scrollHeight > el.clientHeight)) {
      if (width === 1280) {
        await address.focus();
        await page.getByRole('tooltip').getByText(profiles[2].addresses[0]).waitFor();
      }
      await activate(longToggle);
      assert.ok(await address.evaluate(el => el.scrollHeight <= el.clientHeight));
      await activate(longToggle);
    }
    if (pictures) {
      const edit = target.getByRole('button', { name: /编辑档案.*小林.*樱花町/ });
      if (width === 1280) {
        await edit.focus();
        await page.getByRole('tooltip').getByText('编辑档案').waitFor();
        assert.equal(await edit.evaluate(el => getComputedStyle(el).outlineWidth), '2px');
      }
      await activate(edit);
      await root.locator('#addresses_1').waitFor();
      assert.equal(await root.getByText(/C000126/).count(), 0);
      assert.equal(await page.locator('#addresses_1').inputValue(), sample.addresses[1]);
      await activate(button(/取\s*消/));
    }
    await activate(target.locator('button:has(.anticon-link)'));
    const picker = target.getByRole('combobox');
    await picker.press('ArrowDown');
    await page.locator('.customer-options .ant-select-item-option').first().waitFor();
    await picker.press('Enter');
    const confirm = target.locator('.customer-link .ant-btn-primary');
    await confirm.waitFor();
    await record('link', false);
    await activate(confirm);
    await target.getByText(/已关联 · 小林/).waitFor();
    assert.deepEqual(links, [['POST', '/api/merchant/customer-profiles/' + sample.id + '/link', { accountId: 701 }]]);
    await page.close();
    return;
  }
  if (pictures) {
    await root.getByText('暂无客户档案').waitFor();
    await button(/新建档案/).press('Enter');
    await page.locator('#alias').fill(sample.alias);
    await page.keyboard.press('Tab');
    assert.equal(await page.locator('#phone').evaluate(el => getComputedStyle(el).outlineWidth), '2px');
    await record('create');
    await button(/保存档案/).click();
    await root.locator('.customer-identity').getByText(sample.alias).waitFor();
  }
  await root.locator('.customer-tools button:has(.anticon-edit)').click();
  await page.locator('#alias').waitFor();
  if (pictures) {
    await page.locator('#phone').fill(sample.phone);
    for (const [i, address] of sample.addresses.entries()) {
      await button(/添加地址/).click();
      await page.locator('#addresses_' + i).fill(address);
      await button(/添加社交账号/).click();
      await page.locator('#socials_' + i + '_platform').fill(sample.socials[i].platform);
      await page.locator('#socials_' + i + '_handle').fill(sample.socials[i].handle);
    }
  }
  await record('edit');
  if (pictures) {
    await button(/保存档案/).click();
    await button(/展开详情/).click();
    await root.getByText(sample.addresses[1]).waitFor();
    await page.reload();
    await root.getByText(/sora_demo/).waitFor();
  } else {
    await root.locator('.customer-editor .customer-actions button').first().click();
  }
  await root.locator('.customer-tools button:has(.anticon-link)').click();
  const picker = root.getByRole('combobox');
  await picker.press('ArrowDown');
  await page.locator('.customer-options .ant-select-item-option').first().waitFor();
  await picker.press('Enter');
  await root.locator('.customer-link .ant-btn-primary').waitFor();
  await record('profiles');
  if (pictures) {
    await button(/编辑档案/).click();
    await page.locator('#phone').fill('');
    for (let i = 0; i < 4; i++) await root.locator('.customer-entry button').first().click();
    await button(/保存档案/).click();
    await root.locator('.customer-profile').first().waitFor();
    await page.reload();
    await root.locator('.customer-identity').getByText(sample.alias).waitFor();
    assert.equal(await root.locator('.customer-detail').count(), 0);
    await record('cleared');
    await page.goto(base + '/admin/orders');
    const draft = page.locator('.draft-customer');
    await draft.scrollIntoViewIfNeeded();
    await draft.click();
    await page.locator('.customer-options').getByText(/C000126/).click();
    await draft.locator('.ant-select-selection-item').filter({ hasText: 'C000126' }).waitFor();
    await record('draft', false);
    await draft.locator('xpath=ancestor::div[contains(@class,"ant-card-body")]').screenshot({
      path: output + '/draft-' + width + '.png', animations: 'disabled'
    });
  }
  await page.close();
};

try {
  for (const locale of ['zh-CN', 'en-US', 'ja-JP', 'zh-TW']) {
    const widths = locale === 'zh-CN' ? (listOnly ? [1280, 1024, 390, 767, 768] : [390, 1280, 767]) : [390, 767];
    for (const width of widths) await capture(width, locale);
  }
  assert.deepEqual(report.errors, []);
} finally {
  // Keep the full §9 properties for the reference layouts, and geometry/check results for every state.
  if (listOnly) {
    for (const entry of report.measurements) {
      if (entry.locale !== 'zh-CN' || entry.state !== 'list') delete entry.styles;
    }
  }
  await writeFile(output + '/measurements.json', JSON.stringify(report, null, 2) + '\n');
  await browser.close();
}
