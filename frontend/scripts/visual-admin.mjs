import {chromium} from '@playwright/test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import {createServer} from 'vite';
const dir=process.env.VISUAL_DIR || './.visual-cache/results/';
fs.mkdirSync(dir,{recursive:true});
const server=await createServer({cacheDir:'./.visual-cache',server:{host:'127.0.0.1',port:5713,strictPort:true}});
await server.listen();
const browser=await chromium.launch({executablePath:process.env.CHROME});
const me={id:923456,username:'admin',name:'Mika',roles:['AGENT'],platformAdmin:true,enabled:true,email:'admin@example.test'};
const users=[{id:983456,name:'Yuki Nakamura InternationalDeliveryServicesTokyo',username:'yuki_tokyo_wholesale_account',email:'yuki_tokyo_wholesale_account@example.test',roles:['CUSTOMER','AGENT'],enabled:true},me];
const now='2026-12-18T06:15:00Z',rows=[1,2,3].map(n=>({id:983450+n,buyerId:983456,lastMessageAt:now,supportUnread:n-1,status:'OPEN'})),facts=[{id:'private',fact:'平日下午配送 • TokyoEastInternationalDeliveryServicesCollectionPoint',updatedAt:now}];
const styles={};
try{
for(const [locale,width] of ([['zh-CN',390],['zh-TW',390],['ja-JP',390],['en-US',390],['zh-CN',767],['zh-CN',1280]])){
const page=await browser.newPage({viewport:{width,height:width===1280?800:844},timezoneId:'Asia/Tokyo'});
page.setDefaultTimeout(30000);page.setDefaultNavigationTimeout(120000);page.on('pageerror',e=>console.log(e.message));
await page.addInitScript(({locale,me})=>{localStorage.setItem('bobbuy_locale',locale);localStorage.setItem('bobbuy_auth_user',JSON.stringify(me));localStorage.setItem('bobbuy_access_token','test')},{locale,me});
let writes=[],fail=false;
await page.routeWebSocket(/\/ws/,()=>{});
await page.route('**/*',r=>{
 const req=r.request(),url=new URL(req.url()),p=url.pathname;
 if(url.host!=='127.0.0.1:5713')return r.abort();
 if(!p.startsWith('/api/')&&!p.startsWith('/ws'))return r.continue();
 if(req.method()!=='GET')writes.push([p,req.postData()]);
 if(fail&&p.includes('/buyers/'))return r.fulfill({status:500,json:{message:'Unhandled SQLException 983456'}});
 const data=p.endsWith('/auth/me')?me:p.endsWith('/admin/users')?users:p.endsWith('/settings/ai')?{revision:983456,endpoint:'https://models.example.test/v1',model:'assistant-multilingual-production',apiKeyStored:true,secretKeyReady:true}:p.endsWith('/settings/mail')?{version:983456,host:'smtp.example.test',allowedHosts:['smtp.example.test'],port:465,tlsMode:'TLS',username:me.email,fromAddress:me.email,replyTo:me.email,passwordStored:true,keyReady:true,testRecipients:[users[0].email],enabled:true}:p.includes('/buyers/')||p.endsWith('/memories')?facts:p.endsWith('/conversations')?rows:p.endsWith('/read')?rows[0]:p.includes('/conversations/')?{conversation:rows[0],messages:[{id:983455,senderType:'BUYER',text:'明天下午可以送到吗？',createdAt:now,order:{id:983454,businessId:'private',status:'CONFIRMED',totalAmount:600,currency:'JPY'}}],hasMore:false,cursor:983455}:[];
 return r.fulfill({json:{status:'success',data}})
});
const q=s=>page.locator(s).first();
const visit=async(path,s)=>{if(path==='users')await page.goto('http://127.0.0.1:5713/admin/'+path);else await page.evaluate(path=>{history.pushState({},'', '/admin/'+path);dispatchEvent(new PopStateEvent('popstate'))},path);await q(s).waitFor()};
async function shot(name,sel){
 await page.waitForTimeout(380);
 const key=(locale+width)+'-'+name;
 const metric=await q(sel).evaluate(root=>({overflow:document.documentElement.scrollWidth-innerWidth,controls:[...root.querySelectorAll('button,.ant-input-affix-wrapper,input.ant-input,.ant-select,.ant-checkbox-wrapper,textarea,summary,.ant-pagination-item')].filter(x=>x.offsetWidth&&!x.closest('[hidden]')&&!(x.tagName==='INPUT'&&x.closest('.ant-input-affix-wrapper'))).map(x=>{const s=getComputedStyle(x);return [x.className.split(' ')[0],s.width,s.height,s.minWidth,s.minHeight,s.borderRadius,s.borderColor,s.borderWidth,s.backgroundColor,s.boxShadow]})}));
 assert.doesNotMatch(await q(sel).innerText(),/98345|923456|SQLException|CONFIRMED|private/);
 assert.equal(metric.overflow,0,key);
 assert.deepEqual(metric.controls.filter(c=>parseFloat(c[2])<44),[],key);
 styles[key]=metric;
 console.log(key,metric.overflow,metric.controls.filter(c=>parseFloat(c[2])<44).map(c=>c.slice(0,3).join('/')).join(','));
 await page.screenshot({path:dir+key+'.jpg',quality:78,fullPage:['settings','support'].includes(name)});
}
await visit('users','.accounts-person');await shot('users','.accounts-page');await q('.accounts-table button').click();await shot('edit','.account-editor');
await q('.accounts-footer button').click();
await visit('settings','.mail-fields');await shot('settings','[data-workspace]');
{
 await q('.ai-settings-page footer button:last-child').click();
 await q('.ant-popconfirm').waitFor();
 await shot('restore','.ant-popconfirm');
 await q('.ant-popconfirm button').click();
 assert.equal(writes.length,0)
}
await visit('support','.support-workspace nav button');await q('.support-workspace nav button').click();await q('.support-message').waitFor();await shot('support','.support-workspace');
{
 await q('.support-workspace textarea').fill('draft');
 await page.locator('.support-workspace nav button').nth(1).click();
 assert.equal(await q('.support-workspace textarea').inputValue(),'')
}
await visit('support-memory','.memory-admin');await shot('memory','.memory-admin');
{await q('.memory-admin .ant-select').click();await q('.ant-select-item-option').click()}
await q('.memory-admin-search button').click();await q('.memory-results').waitFor();await shot('results','.memory-admin');await q('.memory-admin .ant-btn-dangerous').click();await shot('confirm','.ant-modal');
{
 const field=q('.ant-modal input'),ok=q('.ant-modal .ant-modal-footer button:last-child');
 await field.fill('DELETE admin');assert(await ok.isDisabled());
 await field.fill('DELETE '+users[0].username);assert(await ok.isEnabled());
 if(locale==='zh-CN'&&width===390){
 await ok.click(); await q('.ant-modal').waitFor({state:'hidden'});
 assert.deepEqual(writes.filter(([path])=>path.includes('/buyers/')),[['/api/memories/admin/buyers/983456',JSON.stringify({confirmation:'DELETE 983456'})]]);
 fail=true;await q('.memory-admin-search button').click();await q('.memory-admin .ant-alert').waitFor();assert.equal(await page.locator('.memory-admin .ant-btn-dangerous').count(),0);await shot('failure','.memory-admin')
 }else{
 await q('.ant-modal .ant-modal-footer button').click();assert.equal(writes.filter(([path])=>path.includes('/buyers/')).length,0)
 }
}
await page.close();
}
}finally{fs.writeFileSync(dir+'styles'+'.json',JSON.stringify(styles,null,1));await browser.close();await server.close()}
