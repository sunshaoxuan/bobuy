import {chromium} from '@playwright/test';
import fs from 'node:fs';
import assert from 'node:assert/strict';
const out=process.env.VISUAL_OUT||'./.clients-visual/';
fs.mkdirSync(out,{recursive:true});
const before=process.argv.includes('before');
const browser=await chromium.launch({executablePath:process.env.CHROME_BIN||process.env.HOME+'/Library/Caches/ms-playwright/chromium_headless_shell-1255/chrome-headless-shell-mac-x64/chrome-headless-shell'});
const user={id:7,username:'demo',name:'Mika',roles:['AGENT']};
const profiles=['小林','小林','高橋千夏とみなとみらいの仲間たち','秋山'].map((alias,i)=>({alias,id:'secret-'+i,profileNumber:'C00000'+i,addresses:i===3?[]:i===1?['東京 上野 2-5','東京 西口 3-7']:['横浜 港北区 '+(i+1)+'-8'],phone:i===0?'000-1234-5678':null,socials:i===1?[{platform:'LINE',handle:'mika'}]:[]}));
const carts=['小林','小林','横浜みなとみらいの共同購入グループ'].map((customerName,i)=>({customerName,customerId:62100+i,id:72100+i,version:92123,openLines:[{id:9000+i,originalRequest:i?'牛奶三盒':'草莓两盒',requestedName:i?'牛奶':'草莓',requestedUnit:'盒',quantity:i?3:2,productName:{},currency:'JPY'}]}));
const text='草莓两盒，选大果';
const order={id:3000,customerId:62100,merchantCustomerAlias:'田中',tripId:3,orderRevision:5,lines:[{itemName:'牛奶',quantity:2,spec:'500 ml'}]};
const repeat=!!process.env.REPEAT_ORDERS;
const repeatedOrders=['09:05:12','10:20:00.001','10:20:00.003','15:35:42'].map((time,index)=>({
 ...order,id:3000+index,createdAt:'2027-01-02T'+time
}));
const parsed={items:[{id:'secret-id',originalName:'草莓',matchedName:'福岡県産 あまおう 草莓 250 g',quantity:2,note:'选大果',confidence:.95}]};
try{for(const [width,locale] of (before?[[390,'zh-CN']]:[[390,'zh-CN'],[1280,'zh-CN'],[767,'zh-CN'],[390,'zh-TW'],[390,'ja-JP'],[390,'en-US']]))for(const route of ['customers','order-desk','live-carts']){
const key=(before?'before-':'')+route+'-'+width+'-'+locale;
if(repeat&&route!=='live-carts')continue;
if(process.env.FILTER&&!new RegExp(process.env.FILTER).test(key))continue;
const page=await browser.newPage({viewport:{width,height:width===390?844:800},reducedMotion:'reduce',serviceWorkers:'block'});
let empty=false;const posts=[];
page.setDefaultTimeout(60000);page.on('pageerror',e=>console.log(e.message.slice(0,150)));
await page.addInitScript(({locale,user})=>{localStorage.setItem('bobbuy_locale',locale);localStorage.setItem('bobbuy_auth_user',JSON.stringify(user));localStorage.setItem('bobbuy_access_token','synthetic');},{locale,user});
await page.route('**/*',r=>{const req=r.request(),url=new URL(req.url()),p=url.pathname;
if(url.origin!=='http://127.0.0.1:5712')return r.abort();
if(!p.startsWith('/api/'))return r.continue();
if(req.method()!=='GET')posts.push([p,req.postData()]);
if(p.endsWith('/live-carts'))return r.fulfill({json:{changes:empty?[]:carts,version:92123}});
if(repeat&&p==='/api/orders')return r.fulfill({json:{status:'success',data:repeatedOrders}});
const data=p.endsWith('/me')?user:p.endsWith('/customer-profiles')?(empty?[]:profiles):p.endsWith('/customers')?(empty?[]:[{name:'田中',customerId:62100,emailVerified:true,merchantApproved:true}]):p.endsWith('/parse')?parsed:p.endsWith('/orders/3000')?order:p==='/api/orders'?(empty?[]:[order,{...order,id:3001,merchantCustomerAlias:'小林',customerId:62101,lines:[{itemName:'草莓',quantity:1,spec:'250 g'}]}]):p==='/api/trips'?[{id:3,deliveryDate:'2027-01-03',deliveryArea:'東京 上野'}]:p.endsWith('secret-1')?profiles[1]:[];
return r.fulfill({json:{status:'success',data}})});
const root=page.locator('main[data-workspace="'+route+'"]');
async function shot(stage){
await page.waitForTimeout(350);
if(!before){
const content=await root.evaluate(el=>el.innerText+[...el.querySelectorAll('[aria-label]')].map(x=>x.ariaLabel).join());
assert(!/secret-|C0000|6210[0-2]|7210[0-2]|92123/.test(content));
}
const info=await root.evaluate(el=>({overflow:document.documentElement.scrollWidth>innerWidth||el.scrollWidth>el.clientWidth+1,buttons:[...el.querySelectorAll('button,input,textarea,.ant-select-selector')].filter(e=>e.offsetWidth&&e.type!=='search'&&e.tabIndex!==-1).map(e=>{const s=getComputedStyle(e);return [e.getAttribute('aria-label')||e.textContent||e.tagName,...['width','height','min-width','min-height','border-radius','border-color','border-width','background-color','box-shadow'].map(k=>s.getPropertyValue(k))]})}));
console.log(key,stage,info.overflow,info.buttons.filter(c=>parseFloat(c[1])<44||parseFloat(c[2])<44).map(c=>c.slice(0,3)));
const file=out+key+'-'+stage;
await page.screenshot({path:file+'.png'});fs.writeFileSync(file+'.json',JSON.stringify(info));
}
console.log('opening',key);await page.goto('http://127.0.0.1:5712/admin/'+route,{waitUntil:'domcontentloaded',timeout:90000});
try{
if(repeat){
 const section=root.locator('.request-targets > section').last();
 await section.locator('button').first().click();
 const options=section.locator('.request-order-list button');
 await options.first().waitFor();
 assert.equal(await options.count(),4);
 assert.equal(await options.filter({hasText:'10:20:00'}).count(),2);
 for(const i of [1,2])assert(await options.nth(i).isDisabled());
 assert(await options.first().isEnabled());
 assert(await options.last().isEnabled());
 await section.scrollIntoViewIfNeeded();
 await options.nth(1).scrollIntoViewIfNeeded();
 assert(await options.evaluateAll(buttons=>buttons.every(b=>b.scrollHeight<=b.clientHeight+1&&b.scrollWidth<=b.clientWidth+1)));
 await shot('repeat');
 assert(!posts.length);await page.close();continue;
}
if(route==='customers'){await root.locator('.customer-profile').first().waitFor();await shot('list');
if(!before&&locale==='zh-CN'&&width===390){
 const row=root.locator('.customer-profile').filter({hasText:'上野'});
 await row.locator('[aria-expanded]').click();await row.getByText('東京 西口 3-7').waitFor();await shot('expanded');
}
await root.locator('.customer-profile').filter({hasText:'上野'}).locator('button').last().click();await root.locator('.customer-editor').waitFor();await shot('edit');
if(!before){
 assert.equal(await root.locator('input[type=tel]').inputValue(),'');
 assert.equal(await root.locator('input[value="東京 西口 3-7"]').count(),1);
 if(locale==='zh-CN'&&width===390){
 await root.locator('button[type=submit]').click();await root.locator('.customer-profile').first().waitFor();assert(posts.some(([p,b])=>p.endsWith('secret-1')&&JSON.parse(b).phone===null));
 empty=true;await page.reload({waitUntil:'domcontentloaded'});await root.locator('.customer-empty').first().waitFor();await shot('empty');
 }
}}
if(route==='order-desk'){const input=root.getByTestId('orderdesk-input');await input.waitFor();if(!process.env.RESULT_ONLY)await shot('empty');await input.fill(text);await root.getByTestId('orderdesk-send').click();await root.locator('.desk-review').getByText(/福岡/).first().waitFor();if(!before&&locale==='en-US')await root.getByText('1 item detected',{exact:true}).waitFor();await shot('result');
if(!before&&locale==='zh-CN'&&width===390){
 await root.locator('.client-match button').click();await root.getByText('匹配已提交').first().waitFor();await shot('mapped');
 assert(posts.filter(([p])=>p.endsWith('/confirm')).length===1);
}}
if(route==='live-carts'){const buttons=root.locator('.request-cart-picker button');await buttons.first().waitFor();await shot('list');await buttons.nth(1).click();await root.locator('textarea').first().fill(text);await root.locator('.request-compose button').first().click();await root.getByText(/福岡/).first().waitFor();await shot('preview');
if(!before){
 const section=root.locator('.request-targets > section').last();
 await section.locator('button').first().click();
 const options=section.locator('.request-order-list button');await options.first().waitFor();
 assert.equal(await section.locator('[aria-pressed=true]').count(),0);
 await options.first().click();await section.locator(':scope > button').last().click();
 await section.locator('.request-verified').waitFor();
 await section.scrollIntoViewIfNeeded();await shot('verified');
 assert.equal(posts.filter(([p])=>p.includes('text-requests')).length,0);
 await buttons.first().click();assert.equal(await section.locator('.request-verified').count(),0);
 if(locale==='zh-CN'&&width===390){
 empty=true;await page.reload({waitUntil:'domcontentloaded'});await root.getByText('还没有待处理的购物车').waitFor();await section.locator('button').first().click();await section.getByText('暂无订单').waitFor();await shot('empty');
 }
}}
}catch(e){console.error((await page.locator('body').innerText()).slice(-380));throw e}
await page.close();
}}finally{await browser.close()}
