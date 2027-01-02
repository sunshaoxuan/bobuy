// Run from frontend with Playwright and local Vite on 5711. Set CHROME for a custom executable.
const {
    chromium
  } = require(process.cwd() + '/node_modules/playwright'),
  fs = require('fs'),
  assert = require('assert'),
  crypto = require('crypto');
const dir = (process.env.EVIDENCE_DIR || 'visual-home-results') + '/',
  before = process.argv.includes('before'),
  origin = 'http://127.0.0.1:5711';
fs.mkdirSync(dir, {
  recursive: true
});
const trips = ['PUBLISHED', 'COMPLETED'].map((status, i) => ({
  id: 87121 + i,
  status,
  agentId: 79321,
  deliveryArea: i ? '横滨南部配送中心' : '东京湾配送中心 EastBayCollectionPointWithLongName',
  deliveryDate: '2027-02-15',
  executionDate: '2027-02-14'
}));
const orders = [{
  tripId: 87121,
  id: 82001,
  businessId: 'draft-42131',
  merchantCustomerAlias: '山田',
  currency: 'JPY',
  totalAmount: 123456,
  status: 'NEW',
  lines: [{
    itemName: 'OrganicLongNameBreakfastCerealFamilyPack',
    quantity: 2,
    unitPrice: 61728
  }]
}];
const risk = process.argv.includes('risk');
if (risk) trips[1].status = 'CANCELLED';
const data = {
  '/api/merchant/trip-cancellations/87122': {
    tripId: 87122,
    status: 'CANCELLED',
    cancelledBy: 79321,
    cancelledAt: '2027-02-01T01:23:00Z',
    reason: '配送日调整',
    orders: [{
      ...orders[0],
      status: 'CANCELLED'
    }]
  },
  '/api/merchant/trip-cancellations/87121': {
    tripId: 87121,
    status: 'PUBLISHED',
    orders
  },
  '/api/trips': trips,
  '/api/orders': orders,
  '/api/metrics': {
    users: 85,
    trips: 2,
    orders: 1,
    gmV: 1234567,
    orderStatusCounts: {
      NEW: 1,
      INTERNAL_STATE: 2
    }
  },
  '/api/procurement/87121/ledger': [{
    ...orders[0],
    customerName: '山田',
    amountDueThisTrip: 1234567,
    amountReceivedThisTrip: 76800,
    amountPendingThisTrip: 1157767
  }],
  '/api/financial/audit/87121': [{
    id: 87025,
    operatorName: 'operator-79321',
    actionType: 'PRICE',
    createdAt: '2027-01-01T00:00:00Z',
    originalValue: '{"version":73241,"amount":340}',
    modifiedValue: '{"skuId":"INTERNAL_STATE","amount":450}'
  }],
  '/api/financial/audit/87121/check-integrity': {
    isValid: true
  },
  '/api/chat/trips/87121': ['Green tea','Coffee','Milk','INTERNAL_STATE'].map((productName, index) => ({
    type: 'IMAGE',
    id: index + 1,
    createdAt: '2027-01-02T0' + index + ':45:00Z',
    senderId: [79321,793210,793210,null][index],
    metadata: {
      productName,
      operatorId: [79321,undefined,79321,undefined][index],
      imageFlowStatus: index===2 ? 'PUBLISH_FAILED' : 'PUBLISHED_TO_MARKET',
      candidateSelectionResult: 'EXACT_MATCH'
    }
  }))
};
(async () => {
  const browser = await chromium.launch({
    executablePath: process.env.CHROME
  });
  try {
    for (const [width, lang] of [[390, 'zh-CN'], [1280, 'zh-CN'], ...(before ? [] : [[767, 'en-US'], [390, 'ja-JP'], [390, 'zh-TW'], [390, 'en-US']])]) {
      const bounds = process.argv.includes('bounds');
      if (bounds && !(width === 390 && lang === 'ja-JP' || width === 1280)) continue;
      const auditOnly = process.argv.includes('audit');
      const key = (auditOnly ? 'actor-' : '') + (bounds ? 'bounds-' : '') + (risk ? "risk-" : "") + (before ? 'before-' : '') + lang + '-' + width;
      const file = dir + key + '.json';
      const previous = fs.existsSync(file) ? JSON.parse(fs.readFileSync(file)) : null;
      const repair = process.argv.includes('repair');
      if (risk && before && width !== 390) continue;
      if (repair ? !previous || previous.stats.delete.cancelFocused : previous) continue;
      const p = await browser.newPage({
        viewport: {
          width,
          height: width === 1280 ? 800 : 844
        },
        reducedMotion: 'reduce'
      });
      p.setDefaultTimeout(120000);
      const stats = {},
        assets = {},
        writes = [];
      p.on('response', async r => {
        let f = new URL(r.url()).pathname;
        if (/\/(Dashboard|Trips|TripDetail|ZenAuditView|App|AuditEntry|useTripList|TripCancellationPanel|visual-home)\.(tsx|css)$/.test(f)) try {
          assets[f] = crypto.createHash('sha256').update(await r.body()).digest('hex');
        } catch {}
      });
      await p.addInitScript(lang => {
        localStorage.setItem('bobbuy_test_role', 'AGENT');
        localStorage.setItem('bobbuy_locale', lang);
      }, lang);
      await p.route('**/*', r => {
        const u = new URL(r.request().url());
        if (u.origin !== origin) return r.abort();
        if (!u.pathname.startsWith('/api/')) return r.continue();
        if (r.request().method() !== 'GET') {
          writes.push(u.pathname);
          return r.abort();
        }
        return r.fulfill({
          json: {
            status: 'success',
            data: data[u.pathname] ?? []
          }
        });
      });
      async function go(route, q) {
        if (p.url() === 'about:blank') await p.goto(origin + '/admin/' + route);else await p.evaluate(route => {
          history.pushState({}, '', '/admin/' + route);
          dispatchEvent(new PopStateEvent('popstate'));
        }, route);
        await p.locator(q).first().waitFor();
        await p.evaluate(() => scrollTo(0, 0));
      }
      async function snap(name, selector) {
        await p.waitForTimeout(480);
        const report = await p.evaluate(sel => {
          let root = document.querySelector(sel),
            v = root.innerText;
          return {
            overflow: document.documentElement.scrollWidth - innerWidth,
            leaks: v.match(/79321|87121|82001|73241|INTERNAL_STATE|enum\.|draft-42131|auditEntry\./g),
            controls: [...root.querySelectorAll('button,a,summary,.ant-picker,input.ant-input,.ant-select-selector,.ant-menu-item')].filter(e => e.offsetWidth).map(e => {
              const c = getComputedStyle(e);
              return [e.innerText || e.ariaLabel || e.className, e.offsetWidth, e.offsetHeight, ...['minWidth', 'minHeight', 'borderRadius', 'borderWidth', 'borderColor', 'backgroundColor', 'boxShadow'].map(k => c[k])];
            })
          };
        }, selector);
        if (name === 'record' || name === 'cancel') report.dialogOverflow = await p.locator('.ant-modal-content').evaluate(e => e.scrollWidth - e.clientWidth);
        stats[name] = report;
        console.log(key, name, report.overflow, report.leaks);
        await p.screenshot({
          path: dir + key + '-' + name + '.png',
          fullPage: !['menu', 'delete', 'cancel', 'record', 'list', 'bottom'].includes(name)
        });
      }
      async function audit() {
        await go('audit/87121', '.audit-entry');
        const rows = p.locator('.zen-val-block');
        const operator = p.locator('[data-testid="zen-audit-operator-filter"]');
        const select = async (control, index) => {
          await control.click();
          await p.locator('.ant-select-dropdown:visible .ant-select-item-option').nth(index).click();
          await p.locator('.ant-select-dropdown:visible').waitFor({state:'hidden'});
        };
        await snap('audit', '.zen-audit-container');
        assert.equal(await rows.count(), 4);
        await operator.click();
        const options = p.locator('.audit-reference-options:visible .ant-select-item-option');
        await options.first().waitFor();
        assert.equal(await options.count(), 4);
        await snap('options','.audit-reference-options');
        stats.optionHeights=await options.evaluateAll(list=>list.map(o=>o.offsetHeight));
        await options.nth(1).click();
        await p.locator('.ant-select-dropdown:visible').waitFor({state:'hidden'});
        assert.equal(await rows.count(),2);
        assert((await rows.allTextContents()).join().includes('Milk'));
        await snap('filtered','.zen-audit-container');
        await select(p.locator('.audit-filters .ant-select').nth(1),6);
        assert.equal(await rows.count(),1);
        assert((await rows.first().innerText()).includes('Milk'));
        await select(p.locator('.audit-filters .ant-select').nth(1),0);
        await select(operator,2);
        assert.equal(await rows.count(),1);
        assert((await rows.first().innerText()).includes('Coffee'));
        await select(operator,0);
        assert.equal(await rows.count(),4);
        assert(!writes.length);
        stats.matches=[4,2,1,1,4];
      }
      if (auditOnly) {
        await audit();
        fs.writeFileSync(file, JSON.stringify({assets,stats,writes})+'\n');
        await p.close();
        continue;
      }
      if (bounds) {
        await go('trips', '.trip-visibility');
        await p.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight));
        await snap('bottom', '.merchant-content');
        if (width === 390) stats.gap = await p.evaluate(() => document.querySelector('.work-dock nav').getBoundingClientRect().top - document.querySelector('.trip-visibility').getBoundingClientRect().bottom);
        fs.writeFileSync(file, JSON.stringify({
          assets,
          stats,
          writes
        }) + '\n');
        await p.close();
        continue;
      }
      if (risk) {
        await go('trips', '.trip-visibility');
        if (!before && width < 768) {
          await p.locator('.trip-list-section').evaluate(e => e.scrollIntoView({
            block: 'end'
          }));
          await snap('list', '.trip-list-section');
        }
        for (const [i, name] of [[1, 'record'], [0, 'cancel']]) {
          await p.locator('.trip-row-actions').nth(i).locator('button').nth(1).click();
          await p.locator('.trip-confirm details').waitFor();
          await snap(name, '.trip-confirm');
          await p.keyboard.press('Escape');
          await p.locator('.trip-confirm').waitFor({
            state: 'hidden'
          });
        }
        assert(!writes.length);
        fs.writeFileSync(file, JSON.stringify({
          assets,
          stats,
          writes
        }) + '\n');
        await p.close();
        continue;
      }
      if (repair) {
        if (width === 390 && lang === 'zh-CN') {
          await go('dashboard', '.dashboard-lists tbody .ant-table-row');
          await snap('dashboard', '.merchant-shell');
        }
        await go('trips', '.trip-visibility');
        await p.locator('.trip-visibility').first().click();
        await p.locator('.trip-visibility-dismiss:focus').waitFor();
        await snap('delete', '.trip-confirm');
        stats.delete.cancelFocused = true;
        await p.keyboard.press('Enter');
        await p.locator('.trip-confirm').waitFor({
          state: 'hidden'
        });
        assert(!writes.length);
        fs.writeFileSync(file, JSON.stringify({
          ...previous,
          repairAssets: assets,
          stats: {
            ...previous.stats,
            ...stats
          }
        }) + '\n');
        await p.close();
        continue;
      }
      await go('dashboard', '.dashboard-lists tbody .ant-table-row');
      await snap('dashboard', '.merchant-shell');
      if (width < 768) {
        await p.locator('.merchant-menu-toggle').click();
        await p.locator('.merchant-drawer .ant-menu').waitFor();
        await snap('menu', '.merchant-drawer');
        await p.keyboard.press('Escape');
        await p.locator('.merchant-drawer').waitFor({
          state: 'hidden'
        });
      }
      await go('trips', '.trip-visibility');
      await snap('trips', '.merchant-content');
      await p.locator('.trip-visibility').first().click();
      await p.locator('.trip-confirm .ant-modal').waitFor();
      if (!before) await p.locator('.trip-visibility-dismiss:focus').waitFor();
      await snap('delete', '.trip-confirm');
      stats.delete.cancelFocused = await p.evaluate(() => document.activeElement === document.querySelector('.trip-confirm .ant-modal-footer button'));
      await p.locator('.trip-confirm .ant-modal-footer button').first().click();
      await p.locator('.trip-confirm').waitFor({
        state: 'hidden'
      });
      await p.locator('.trip-links a').first().click();
      await p.locator('.amount-group').waitFor();
      await snap('detail', '.trip-detail');
      if (width < 768) await p.locator('.work-details summary').click();
      await p.locator('.trip-detail a[href*="section=ledger"]:visible').first().click();
      await p.locator('[data-section=ledger] article').waitFor();
      await snap('ledger', '.trip-detail');
      await p.locator('.trip-detail > a').first().click();
      await p.locator('.trip-visibility').waitFor();
      await audit();
      assert(!writes.length);
      fs.writeFileSync(dir + key + '.json', JSON.stringify({
        assets,
        stats,
        writes
      }) + '\n');
      await p.close();
    }
  } finally {
    await browser.close();
  }
})();
