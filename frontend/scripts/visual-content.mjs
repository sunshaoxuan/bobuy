// Run against local Vite on 5716 only. All API traffic is synthetic.
import {chromium} from '@playwright/test';
import fs from 'node:fs';
import assert from 'node:assert/strict';
const before=process.argv.includes('--before');
const dir='../docs/reports/evidence/visual-content/';
const url='http://127.0.0.1:5716';
fs.mkdirSync(dir,{recursive:true});
const browser=await chromium.launch({executablePath:process.env.CHROMIUM});
const date='2026-12-20T05:00:00Z';
const post={id:71,merchantId:1000,version:9642,published:false,title:'冬日茶会 · Organic Earl Grey & Japanese Roasted Green Tea Selection',updatedAt:date};
const item={id:61,name:'有机红茶 OrganicEarlGreyTeaSelectionForFamilyGatherings500g',itemNumber:'98109',productId:'internal-product',referencePrice:1380,imageUrl:'/tea.svg',gallery:[],publicationProductVersion:9456,publicationReviewHash:'a'.repeat(64),publicationState:'DRAFT'};
const nodes=['食品与饮料','茶与咖啡','有机红茶和季节限定茶礼盒','生活用品'].map((name,i)=>({
 id:'rec-cat-'+i,parentId:i===0||i===3?null:'rec-cat-'+(i-1),sortOrder:i,fullPath:i===3?['rec-cat-3']:Array.from({length:i+1},(_,j)=>'rec-cat-'+j),
 name:{'zh-CN':name,'zh-TW':['食品與飲料','茶與咖啡','紅茶禮盒','生活用品'][i],'ja-JP':['食品・飲料','お茶・コーヒー','季節限定オーガニック紅茶ギフトセット','日用品'][i],'en-US':['Food and beverages','Coffee & Tea','Seasonal organic breakfast tea sampler gift boxes','Household'][i]},productCount:i===2?3:0}));
const preview={importId:'private-import',status:'PREVIEWED',productCountBefore:42,matched:1,newNodes:1,unmatched:0,deferred:1,rows:[
 {rowNumber:2,sku:'98109',breadcrumb:'食品・飲料 ＞ お茶・コーヒー ＞ オーガニック紅茶',sourceTier:'官网面包屑（原文）',outcome:'MATCHED'},
 {rowNumber:3,sku:'1495250',breadcrumb:'食品 ＞ 焙じ茶',flag:'推定',outcome:'DEFERRED'}]};
const extra=process.argv.includes('--invalid');
const menuOnly=process.argv.includes('--menu');
const importsOnly=process.argv.includes('--imports');
const layoutOnly=process.argv.includes('--import-layout');
const other={...item,id:62,itemNumber:'98110',name:'季節限定 · OrganicBreakfastTeaSelectionForAfternoonGatherings500g',catalogDriven:true};
const output=dir+(layoutOnly?'import-layout':importsOnly?'imports':before?'before':'after')+'.json';
const results=fs.existsSync(output)?JSON.parse(fs.readFileSync(output)):{};
const cases=process.argv.slice(2).filter(x=>!x.startsWith('--'));
async function check(locale,width,platform=false){
 if(cases.length&&!cases.includes(locale+width+(platform?'platform':'')))return;
 const invalid=extra;
 const page=await browser.newPage({viewport:{width,height:width===1280?800:844},serviceWorkers:'block'});
 page.setDefaultTimeout(120000);
 const user={id:1000,name:'田中',username:'demo',roles:platform?['CUSTOMER']:['AGENT'],platformAdmin:platform};
 await page.addInitScript(({locale,user})=>{localStorage.setItem('bobbuy_locale',locale);localStorage.setItem('bobbuy_auth_user',JSON.stringify(user));localStorage.setItem('bobbuy_access_token','fixture')},{locale,user});
 const errors=[];
 page.on('pageerror',e=>{console.log(e.stack);errors.push(e.message)});
 await page.route('**/*',route=>{
  const req=route.request(),u=new URL(req.url()),p=u.pathname;
  if(u.origin!==url)return route.abort();
  if(p==='/tea.svg')return route.fulfill({contentType:'image/svg+xml',body:'<svg xmlns="http://www.w3.org/2000/svg" width="140" height="140"><rect width="140" height="140" fill="#ede7d8"/><rect x="35" y="18" width="70" height="104" rx="6" fill="#394b39"/><text x="52" y="74" fill="white">TEA</text></svg>'});
  if(!p.startsWith('/api/'))return req.method()==='GET'?route.continue():route.abort();
  if(req.method()!=='GET' && !p.endsWith('/preview')){errors.push(p);return route.abort();}
  const data=p.includes('/product-reviews/')?{average:null,count:0,distribution:[]}:p.endsWith('/issue-date')?{issueDate:'2026-12-19',source:'REVIEWED_SOURCE',reviewedBy:85927,reviewedAt:date,sourceRef:'https://example.org/tea',sourceHash:'a'.repeat(64),version:9642}:({'/api/category-tree/import/preview':{revision:'9642',fileHash:'fixture',valid:true,rows:[{...nodes[2],row:2,action:'UPDATE',errors:[]}]},'/api/auth/me':user,'/api/category-tree':nodes,'/api/category-path-import/preview':invalid?{...preview,unmatched:2,matched:0,deferred:0,newNodes:0,rows:preview.rows.map((r,i)=>({...r,outcome:'UNMATCHED',reason:i?'Operation must be KEEP or ASSIGN':'Product identity/version changed; export or preview again'}))}:preview,
   '/api/merchant/recommendations':[post,{...post,id:72,title:'春のお茶便り',published:true,publishedAt:date,publisherName:'田中'}],
   '/api/merchant/recommendations/71':{post,body:'冬天的午后，泡一杯热茶。',items:[{...item,translationSource:'b'.repeat(64)},...(layoutOnly?[other]:[])]},
   '/api/merchant/recommendation-taxonomy':{categories:[],suppliers:[]}})[p]??[];
  return route.fulfill({json:{status:'success',data}});
 });
 async function shot(state,selector){

  const key=(before?'before':'after')+'-'+locale+'-'+width+'-'+(platform?'platform-':'')+state;
  await page.locator(selector).first().waitFor();await page.waitForTimeout(350);
  if(['move','rename','unlink'].includes(state))await page.locator(selector).first().evaluate(e=>Promise.all(e.getAnimations({subtree:true}).filter(a=>a.effect.getTiming().iterations!==Infinity).map(a=>a.finished.catch(()=>{}))));
  const stats=await page.locator(selector).first().evaluate(root=>{
   const controls=[...root.querySelectorAll('button,a,input:not([type=checkbox]),textarea,.ant-checkbox-wrapper,.ant-select-selector,summary')].filter(e=>e.offsetWidth&&!e.closest('.ant-select-selection-search'));
   const small=controls.filter(e=>e.offsetHeight<44||e.offsetWidth<44).map(e=>[e.innerText?.slice(0,16)||e.getAttribute('aria-label')||e.className,e.offsetWidth,e.offsetHeight]);
   const sample=Object.fromEntries(['.ant-btn-primary','button','input.ant-input','textarea','.ant-checkbox-wrapper','.ant-select-selector','a'].map(k=>{
    const el=controls.find(e=>e.matches(k));return [k,el&&Object.fromEntries(['width','height','min-width','min-height','border-radius','border-color','border-width','background-color','box-shadow'].map(prop=>[prop,getComputedStyle(el).getPropertyValue(prop)]))];
   }));
   const file=root.querySelector('.ant-upload-list-item-name');
   const filename=file&&{clipped:file.scrollWidth>file.clientWidth,removeOpacity:getComputedStyle(root.querySelector('.ant-upload-list-item-actions button')).opacity};
   const table=root.querySelector('.ant-table-content');
   return {tableOverflow:table&&table.scrollWidth-table.clientWidth,filename,overflow:document.documentElement.scrollWidth-innerWidth,small,sample,exposed:root.innerText.match(/85927|9456|9642|internal-product|private-import|rec-cat-\d+|\b[A-Z]+_[A-Z_]+\b/g)};
  });
  results[key]=stats; console.log(key,stats.overflow,JSON.stringify(stats.small.slice(0,8)),stats.exposed,errors);
  await page.screenshot({path:dir+key+'.png',animations:'disabled'});
  if(!before){
   assert.equal(stats.overflow,0,key);
   assert.equal(stats.exposed,null,key);
   if(state!=='menu')assert.deepEqual(stats.small,[],key);
   if(stats.filename)assert.deepEqual(stats.filename,{clipped:false,removeOpacity:'1'},key);
   if(state==='import'||state==='structure')assert.equal(stats.tableOverflow,0,key);
  }
 }
 // A synthetic paste on the button reaches onPaste without invoking readClipboard.
 async function checkImport(kind,checkInvalid,checkDownload){
  const gallery=kind==='gallery';
  const selector=gallery?'.rec-gallery-admin':'.rec-localization';
  const area=page.locator(selector).first();
  const group=area.getByRole('group',{name:gallery?'图集 JSON':'多语 JSON',exact:true});
  const button=name=>area.getByRole('button',{name,exact:true});
  const previewButton=button('校验并加入预览');
  const paste=async text=>{
   await group.getByRole('button',{name:'粘贴完整内容'}).evaluate((target,text)=>{
    const clipboardData=new DataTransfer();
    clipboardData.setData('text/plain',text);
    target.dispatchEvent(new ClipboardEvent('paste',{bubbles:true,cancelable:true,clipboardData}));
   },text);
   await group.getByText('已接收，可重新粘贴替换').waitFor();
  };
  const capture=async state=>{
   if(!importsOnly)return;
   await group.evaluate(e=>e.scrollIntoView({block:'center'}));
   await shot(kind+'-'+state,selector);
  };
  await group.getByText('等待粘贴').waitFor();
  if(gallery)await area.locator('input[type=file]').setInputFiles({name:'tea.png',buffer:Buffer.from('fixture'),mimeType:'image/png'});
  assert.ok(await previewButton.isDisabled());
  if(checkInvalid){
   await paste('{');
   await previewButton.click();
   const alert=area.locator('.ant-alert-error');
   await alert.waitFor();
   assert.match(await alert.innerText(),gallery?/请核对商品货号/:/请用最新的商品模板/);
   assert.doesNotMatch(await area.innerText(),/JSON.parse|SyntaxError|Unexpected/);
   assert.equal(await area.locator('table').count(),0);
   await capture('invalid');
  }
  const row=gallery?{itemId:item.id,itemNumber:item.itemNumber,mode:'replace',
   images:[{fileName:'tea.png',sourceUrl:'https://example.org/tea',assetKey:'sample'}]}:
   {itemId:item.id,sourceHash:'b'.repeat(64),translations:{'zh-CN':{name:'茶会红茶'},'zh-TW':{name:'茶會紅茶'},'en-US':{name:'Tea time'}}};
  await paste(JSON.stringify([row]));
  if(checkDownload){
   const pending=page.waitForEvent('download');
   await button(gallery?'导出图集匹配模板':'导出当前条目模板').click();
   const file=await pending;
   assert.equal(file.suggestedFilename(),kind+'.json');
   const rows=JSON.parse(fs.readFileSync(await file.path(),'utf8'));
   const blank={name:'',specification:'',description:'',offerNotes:''};
   assert.deepEqual(rows,[gallery?{itemId:item.id,itemNumber:item.itemNumber,mode:'append',images:[]}:
    {itemId:item.id,sourceHash:row.sourceHash,source:{postId:post.id,itemNumber:item.itemNumber,jaName:item.name},
     specification:'',description:'',translations:{'zh-CN':blank,'zh-TW':blank,'en-US':blank}}]);
  }
  await previewButton.click();
  const table=area.locator('table');
  await table.waitFor();
  const text=await table.innerText();
  assert.ok(text.includes(item.itemNumber));
  for(const value of gallery?['替换']:['茶会红茶','茶會紅茶','Tea time'])assert.ok(text.includes(value),value);
  assert.equal(await area.locator('.ant-alert-error').count(),0);
  assert.doesNotMatch(await area.innerText(),/itemId|sourceHash|assetKey|postId|b{64}/);
  if(gallery)assert.ok(await area.locator('.ant-btn-primary').isDisabled());
  await capture('preview');
  await button('清除内容').click();
  await group.getByText('等待粘贴').waitFor();
  assert.ok(await previewButton.isDisabled());
  assert.equal(await table.count(),0);
  console.log(kind,'OK',{checkInvalid,checkDownload});
 }
 async function checkLayout(){
  await page.goto(url+'/admin/recommendations?post=71');
  const gallery=page.locator('.rec-gallery-admin');
  const chooseLabel={'zh-CN':'批量选择已核官方图片','zh-TW':'批次選取已核官方圖片','en-US':'Select verified official image files','ja-JP':'確認済み公式画像を一括選択'};
  const choose=gallery.getByRole('button',{name:chooseLabel[locale],exact:true});
  await choose.waitFor();
  const names=['OrganicBreakfastTeaSelectionForAfternoonGatherings500g.png','tea.jpg'];
  const chooser=page.waitForEvent('filechooser');
  await choose.focus();await choose.press('Enter');
  const picker=await chooser;
  assert.ok(picker.isMultiple());
  await picker.setFiles(names.map((name,i)=>({name,mimeType:i?'image/jpeg':'image/png',buffer:Buffer.from('fixture')})));
  await gallery.locator('li').first().waitFor();
  assert.deepEqual(await gallery.locator('.rec-gallery-files li').allTextContents(),names);
  const selected=gallery.locator('.ant-select-selection-item');
  const readable=async locator=>locator.evaluateAll(els=>els.every(e=>e.clientWidth>0&&e.scrollWidth<=e.clientWidth+1&&e.scrollHeight<=e.clientHeight+1));
  assert.ok((await selected.innerText()).includes(item.name));
  await gallery.locator('[role=group]').first().evaluate(e=>e.scrollIntoView({block:'center'}));
  await shot('gallery-layout','.rec-gallery-admin');
  assert.ok(await readable(selected),'selected name clipped');
  await gallery.locator('.ant-select-selector').click();
  const options=page.locator('.rec-gallery-options:visible .ant-select-item-option-content');
  await options.nth(1).waitFor();
  assert.ok(await readable(options),'option name clipped');
  await options.nth(1).click();
  await gallery.getByText(other.name,{exact:true}).first().waitFor();
  assert.equal(await selected.innerText(),other.name);
  assert.ok(await readable(selected),'catalog name clipped');
  const translations=page.locator('.rec-localization');
  const payload=[{itemId:item.id,sourceHash:'b'.repeat(64),translations:{'zh-CN':{name:'茶会红茶',specification:'500g'},'zh-TW':{name:'茶會紅茶'},'en-US':{name:'Tea time'}}}];
  await translations.locator('[role=group] button').first().evaluate((target,text)=>{
   const clipboardData=new DataTransfer();
   clipboardData.setData('text/plain',text);
   target.dispatchEvent(new ClipboardEvent('paste',{bubbles:true,cancelable:true,clipboardData}));
  },JSON.stringify(payload));
  await translations.locator('[role=group] + button').click();
  const cells=translations.locator('tbody tr.ant-table-row td');
  await cells.first().waitFor();
  const values=await cells.allTextContents();
  assert.equal(values.length,5);
  for(const [i,value] of [item.itemNumber,item.name,'茶会红茶','茶會紅茶','Tea time'].entries())assert.ok(values[i].includes(value),value);
  assert.ok(values[2].includes('500g'));
  await translations.locator('table').evaluate(e=>e.scrollIntoView({block:'center'}));
  await shot('translations-layout','.rec-localization');
  assert.ok(await readable(cells),'translation cells clipped');
  assert.equal(await translations.locator('.ant-table-content').evaluate(e=>e.scrollWidth-e.clientWidth),0);
 }
 try{
 if(layoutOnly){await checkLayout();return;}
 if(importsOnly){
  await page.goto(url+'/admin/recommendations?post=71');
  for(const kind of ['gallery','translations'])await checkImport(kind,true,true);
  return;
 }
 if(menuOnly&&platform){
   await page.goto(url+'/admin/category-tree');await page.locator('.category-tree-row').first().waitFor();
   await page.locator('.merchant-menu-toggle').click();
   const menu=page.locator('.merchant-drawer');
   await menu.locator('a[href="/admin/category-path-import"]').waitFor();
   assert.equal(await menu.locator('a[href="/admin/category-tree"]').count(),1);
   assert.equal(await menu.locator('a[href="/admin/recommendations"]').count(),0);
   const key='after-zh-CN-390-platform-menu';
   await shot('menu','.merchant-drawer');
   await page.waitForTimeout(500);
   const row=menu.locator('a[href="/admin/category-path-import"]');
   const hit=await row.evaluate(link=>{
    const box=link.closest('li').getBoundingClientRect();
    return {width:box.width,height:box.height,pseudo:getComputedStyle(link,'::before').position,
      atEdge:document.elementFromPoint(box.right-12,box.top+6)?.closest('a')===link};
   });
   results[key].menuHit=hit;console.log(hit);
   return;
 }
 if(invalid){
   await page.goto(url+'/admin/category-path-import');
   await page.locator('.mapping-upload input').setInputFiles({name:'changed.csv',buffer:Buffer.from('fixture'),mimeType:'text/csv'});
   await page.locator('.mapping-upload .ant-btn-primary').click();
   const table=page.locator('.content-category-preview');
   await table.waitFor();assert.match(await table.innerText(),/商品资料已变更/);assert.match(await table.innerText(),/保留原分类/);
   await table.evaluate(e=>e.scrollIntoView({block:'center'}));await shot('invalid','.category-import');
   assert.ok(await page.locator('.category-import-actions .ant-btn-primary').isDisabled());
   await page.evaluate(()=>{history.pushState({},'', '/admin/recommendations?post=71');window.dispatchEvent(new PopStateEvent('popstate'))});
   await checkImport('gallery',true,false);
   await page.locator('#rec-batch').fill('{');
   await page.locator('.rec-uploads button').last().click();
   await page.locator('.rec-editing .ant-alert-error').first().waitFor();assert.doesNotMatch(await page.locator('.rec-editing').innerText(),/JSON.parse|SyntaxError|Unexpected/);
   return;
 }
 await page.goto(url+'/admin/category-path-import');
 await page.locator('.mapping-upload input').setInputFiles({name:'WinterCategoryMappingDecember2026JapanSeasonalTea.xlsx',buffer:Buffer.from('fixture'),mimeType:'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'});
 if(!before)await shot('file','.mapping-upload');
 await page.locator('.mapping-upload .ant-btn-primary').click();
 await page.locator('.category-import-summary').waitFor();
 await page.locator('.category-import-summary').evaluate(e=>e.scrollIntoView({block:'center'}));
 await shot('import','.category-import');
 assert.ok(await page.locator('.category-import-actions .ant-btn-primary').isDisabled());
 await page.locator('.category-import-actions label').click();
 assert.ok(await page.locator('.category-import-actions .ant-btn-primary').isEnabled());
 await page.locator('#category-import-deferred').fill('98109');assert.equal(await page.locator('.category-import-actions').count(),0);
 await page.evaluate(()=>{history.pushState({},'', '/admin/category-tree');window.dispatchEvent(new PopStateEvent('popstate'))});
 const groups=page.locator('.category-tree-row .category-tree-actions');
 await groups.first().waitFor();
 assert.ok(await groups.first().locator('button').last().isDisabled());
 await page.locator('.category-tree-row').first().evaluate(e=>e.scrollIntoView({block:'center'}));await shot('tree','.category-tree-management');
 await groups.nth(2).locator('button').nth(2).click();await shot('move','.category-tree-dialog');
 await page.locator('.category-tree-dialog .ant-modal-close').click();
 await page.locator('.category-tree-dialog').first().waitFor({state:'hidden'});
 if(!before){
  await groups.nth(2).locator('button').nth(1).click();await shot('rename','.category-tree-dialog');await page.locator('.category-tree-dialog .ant-modal-close').click();
  await page.locator('.category-tree-dialog').first().waitFor({state:'hidden'});
  const area=page.locator('.category-structure-transfer');
  await area.locator('input[type=file]').setInputFiles({name:'tree.csv',buffer:Buffer.from('fixture'),mimeType:'text/csv'});
  await area.locator('.category-tree-actions > button').last().click();
  await area.locator('table').waitFor();await area.evaluate(e=>e.scrollIntoView({block:'center'}));await shot('structure','.category-structure-transfer');
  assert.ok(await area.locator('.ant-btn-primary').isDisabled());
 }
 if(platform){assert.equal(await page.locator('a[href="/admin/recommendations"]').count(),0);return;}
 await page.evaluate(()=>{history.pushState({},'', '/admin/recommendations');window.dispatchEvent(new PopStateEvent('popstate'))});await shot('list','.rec-managing');
 await page.locator('.rec-collection').first().click();
 await shot('edit','.rec-editing');
 await page.locator('.rec-issue-date-host > button').click();
 await page.locator('.rec-issue-date-host dl').waitFor();
 await shot('date','.rec-issue-date-host');

 await page.locator('.rec-issue-date-host > button').click();
 await page.locator('.rec-product').first().evaluate(e=>e.scrollIntoView({block:'center'}));await shot('item','.rec-linked');
 if(!before){
  await page.locator('.rec-product-actions .ant-btn-dangerous').first().click();await shot('unlink','.rec-unlink-dialog');
  await page.locator('.rec-unlink-dialog .ant-btn-default').click();
  if(width===390&&locale==='zh-CN'){
   for(const kind of ['gallery','translations'])await checkImport(kind,false,true);
  }
 }
 }catch(e){console.log(errors,(await page.locator('body').innerText()).slice(-550));throw e;}
 finally{await page.close();fs.writeFileSync(output,JSON.stringify(results,null,2)+'\n');assert.deepEqual(errors,[]);}
}
try{
 if(layoutOnly){
  for(const locale of ['zh-CN','en-US','ja-JP','zh-TW'])await check(locale,390);
  for(const width of [767,1280])await check('zh-CN',width);
 }
 else if(menuOnly)await check('zh-CN',390,true);
 else if(extra||importsOnly)await check('zh-CN',390);
 else {
 await check('zh-CN',390);
 if(!before){for(const locale of ['en-US','ja-JP','zh-TW'])await check(locale,390);await check('zh-CN',767);await check('zh-CN',1280);await check('zh-CN',390,true);}
 }
}finally{await browser.close();}
