import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, writeFile } from 'node:fs/promises';
import { chromium } from '@playwright/test';

const base = 'http://127.0.0.1:5187';
const output = '../docs/reports/evidence/merchant-customer-management';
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
const report = { chromium: browser.version(), assets: {}, measurements: [], errors: [] };
const capture = async (width, locale) => {
  const desktop = width === 1280;
  const pictures = locale === 'zh-CN' && width !== 767;
  const page = await browser.newPage({ viewport: { width, height: desktop ? 800 : 844 }, reducedMotion: 'reduce' });
  page.setDefaultTimeout(12000);
  page.on('pageerror', error => report.errors.push(error.message));
  if (desktop) page.on('response', async response => {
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
  let rows = pictures ? [] : [sample];
  await page.route('**/*', route => {
    const req = route.request();
    const url = new URL(req.url());
    if (url.origin !== base) return route.abort();
    if (!url.pathname.startsWith('/api/')) return route.continue();
    const ok = data => route.fulfill({ json: { status: 'success', data } });
    if (url.pathname === '/api/merchant/customers') return ok(accounts);
    if (url.pathname.startsWith('/api/merchant/customer-profiles')) {
      if (req.method() === 'GET') return ok(rows);
      const body = req.postDataJSON();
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
    const result = await page.evaluate(() => {
      const area = document.querySelector('.merchant-customers') || document.querySelector('.draft-customer');
      const nodes = [...area.querySelectorAll('button, input.ant-input, .ant-select-selector')];
      const bad = [];
      const styles = {};
      for (const node of nodes) {
        const css = getComputedStyle(node);
        const rect = node.getBoundingClientRect();
        const kind = node.matches('button') ? (node.matches('.ant-btn-primary') ? 'primary' : 'secondary') : node.tagName;
        if (node.matches(':focus-visible')) styles.focus = { border: css.borderColor, outline: css.outline };
        styles[kind] ??= Object.fromEntries(['width','height','min-width','min-height','border-radius','border-color',
          'border-width','background-color','box-shadow'].map(key => [key, css.getPropertyValue(key)]));
        if (rect.height < 44 || rect.width < 44 || css.borderRadius !== '8px' || rect.right > innerWidth + 1)
          bad.push([node.id || node.innerText, rect.width, rect.height, css.borderRadius]);
      }
      for (const node of area.querySelectorAll('h1,h2,h3,p,button,label,.customer-detail,.customer-actions,.ant-select-selection-item')) {
        if (node.scrollWidth > node.clientWidth + 1 && node.clientWidth) bad.push(node.innerText);
      }
      return { pageWidth: document.documentElement.scrollWidth, controls: nodes.length, styles, bad };
    });
    report.measurements.push({ locale, width, state, ...result });
    if (result.bad.length || result.pageWidth > width) report.errors.push({ locale, width, state, bad: result.bad, pageWidth: result.pageWidth });
    if (screenshot) {
      await page.evaluate(() => scrollTo(0, 0));
      await page.screenshot({ path: output + '/' + state + '-' + width + '.png', fullPage: true, animations: 'disabled' });
    }
    console.log(locale, width, state, result.pageWidth, result.bad);
  }
  await page.goto(base + '/admin/customers');
  await root.getByText('Alex Chen').waitFor();
  if (pictures) {
    await root.getByText('暂无客户档案').waitFor();
    await button(/新建档案/).press('Enter');
    await page.locator('#alias').fill(sample.alias);
    await page.keyboard.press('Tab');
    assert.equal(await page.locator('#phone').evaluate(el => getComputedStyle(el).outlineWidth), '2px');
    await record('create');
    await button(/保存档案/).click();
    await root.getByText(/C000126/).waitFor();
  }
  await root.locator('article').first().locator('button').last().click();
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
    await root.getByText(sample.addresses[1]).waitFor();
    await page.reload();
    await root.getByText(/sora_demo/).waitFor();
  } else {
    await root.locator('.customer-editor .customer-actions button').first().click();
  }
  await root.locator('article').first().locator('button').first().click();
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
    await root.locator('article').first().waitFor();
    await page.reload();
    await root.getByText(/C000126/).waitFor();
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
    for (const width of locale === 'zh-CN' ? [390, 1280, 767] : [390, 767]) await capture(width, locale);
  }
  assert.deepEqual(report.errors, []);
} finally {
  await writeFile(output + '/measurements.json', JSON.stringify(report, null, 2) + '\n');
  await browser.close();
}
