import ViewportProductGrid,{useCatalogGridMetrics} from '../components/ViewportProductGrid';
import {useVisibleCatalog} from '../useVisibleCatalog';
import CategoryImage from '../components/CategoryImage';
import {useProgressiveCatalog} from '../useProgressiveCatalog';
import {useShoppingScroll} from '../useShoppingScroll';
import CategoryShortcuts from '../components/CategoryShortcuts';
import CatalogDock from '../components/CatalogDock';
import ShoppingNavigation from '../components/ShoppingNavigation';

import {catalogBatch} from '../catalogBatch';
import ProductSort from '../components/ProductSort';
import CompactProductCard from '../components/CompactProductCard';
import {useCallback,useEffect,useMemo,useRef,useState} from 'react';
import {Alert,Button,Drawer,Empty,Modal,Spin,Tooltip} from 'antd';
import {PlusOutlined,ReloadOutlined} from '@ant-design/icons';
import {Link,useLocation,useSearchParams} from 'react-router-dom';
import {storefrontApi,productMarkerApi,type BrowseFacet,type ProductMarkerDefinition,type PublicCatalogEntry,type ProductBrowseCard,type StoreProduct} from '../api';
import {localizedContent,useI18n,type Locale} from '../i18n';
import {productLocaleText} from '../productLocaleText';
import {ProductBrand} from '../components/ProductMetadata';
import {RecommendationImageViewer} from '../components/RecommendationImageViewer';
import {ConsumerDetail,ProductDetailCode,ProductDetailSpecs} from '../components/ConsumerDetail';
import ReservationAdd from '../components/ReservationAdd';
import CatalogReferenceHistory from '../components/CatalogReferenceHistory';
import {productDetailContent} from '../productDetailContent';
import {selectReferenceOffers} from '../referencePriceDisplay';
import {recommendationText} from '../recommendationText';
import SellingPrice from '../components/SellingPrice';
import {selectedNode} from '../storeNavigation';
import {useBrowsePages,useSectionActivation,useNextBrowsePage,useBoundedSales} from '../browsePaging';
import {useReadRecovery} from '../hooks/useReadRecovery';
import {isRecoverableReadError} from '../readRecovery';
import {BrowseFilters,BrowseError} from '../components/BrowseSupport';
import ProductMarkerBadges from '../components/ProductMarkerBadges';
import {selectedOfferSource} from '../components/selectedOfferSource';

import ProductMarkerEditor from '../components/ProductMarkerEditor';
import {useUserRole} from '../context/UserRoleContext';
import {useJapaneseDay} from '../recommendationSchedule';

import '../recommendations.css';
import '../public-catalog.css';

type CatalogIdentity=Pick<PublicCatalogEntry,"productId"|"merchantId"|"name"|"itemNumber">;
type Props={onNavigation?:(categories:BrowseFacet[])=>void;query?:string;products:StoreProduct[];quantities:Record<string,number>;onAdd:(product:StoreProduct)=>void;canBuy:(product:StoreProduct)=>boolean;autoPaused?:boolean;purchasePending?:boolean;showUnavailable?:boolean;onSales?:(values:StoreProduct[])=>void;merchantId?:number};
export function catalogText(values:Record<string,string>,locale:Locale) {
  const picked=productLocaleText(values,locale);
  return {value:picked.value,language:picked.language,fallback:!!picked.value&&picked.language!==locale};
}

export default function PublicProductCatalog(props:Props) {
  const {t,locale}=useI18n(),{user,isMerchant,isAuthenticated,loading}=useUserRole();
  const location=useLocation();
  const day=useJapaneseDay();
  const [editing,setEditing]=useState<CatalogIdentity>(),[dirty,setDirty]=useState(false),[refresh,setRefresh]=useState(0);
  const busy=useRef(false),confirming=useRef(false);
  const [detailOpen,setDetailOpen]=useState(false);
  const onDetailChange=useCallback((_kind:'marked'|'all',open:boolean)=>setDetailOpen(open),[]);
  const [datasetChanged,setDatasetChanged]=useState(false);
  const dataset=useRef<{group:string;tokens:Record<string,string>}>({group:"",tokens:{}});
  const authKey=JSON.stringify([user?.id,isMerchant,isAuthenticated,loading,day]);
  const group=JSON.stringify([props.merchantId??selectedNode(location.search),props.query??'',locale,refresh,authKey]);
  if(dataset.current.group!==group)dataset.current={group,tokens:{}};
  useEffect(()=>{setDatasetChanged(false);},[group]);
  const checkDataset=(kind:string,token:string)=>{if(Object.entries(dataset.current.tokens).some(([key,value])=>key!==kind&&value!==token)){setDatasetChanged(true);return false;}dataset.current.tokens[kind]=token;return true;};
  function refreshCatalog(){setDatasetChanged(false);setRefresh(value=>value+1);}
  // Visibility alone is not a dataset change. Explicit refresh, identity and Japanese-day changes remain authoritative.
  const autoPaused=!!props.autoPaused||!!editing||detailOpen||datasetChanged;
  const manager=!!isAuthenticated&&!loading&&isMerchant&&!!user;
  useEffect(()=>{setEditing(undefined);setDirty(false);busy.current=false;},[user?.id,isMerchant,isAuthenticated,loading]);
  const canEdit=(entry:CatalogIdentity)=>manager&&user?.id===entry.merchantId;
  const editable=editing&&canEdit(editing)?editing:undefined;
  function openEditor(entry:CatalogIdentity){if(editing||busy.current||!canEdit(entry))return;setDirty(false);setEditing(entry);}
  function closeEditor(){
    if(busy.current||confirming.current)return;
    if(!dirty){setEditing(undefined);return;}
    confirming.current=true;
    Modal.confirm({title:t('marker.discard'),onOk:()=>{if(!busy.current)setEditing(undefined);},afterClose:()=>{confirming.current=false;}});
  }
  return <>{datasetChanged&&<BrowseError error="browse.changed" changed retry={refreshCatalog} refresh={refreshCatalog}/>} {manager&&<aside className="marker-management-scope" aria-label={t('marker.context_title')}><strong>{t('marker.context_owner',{name:user.name||user.username||String(user.id)})}</strong><p>{t('marker.context_hint')}</p></aside>}<CatalogSection {...props} autoPaused={autoPaused} kind="all" refresh={refresh} authKey={authKey} acceptDataset={token=>checkDataset("all",token)} onRefresh={refreshCatalog} onEdit={openEditor} canEdit={canEdit} onDetailChange={onDetailChange}/>
    <Drawer className="marker-drawer" title={t('marker.assigned')} width="min(100vw,620px)" open={!!editable} onClose={closeEditor} maskClosable={false} destroyOnClose>
      {editable&&<><div className="marker-product-context"><strong lang={catalogText(editable.name,locale).language}>{localizedContent(editable.name,locale)||t('rec.not_stated')}</strong><span>{t('rec.code')}: {editable.itemNumber||t('rec.not_stated')}</span></div><ProductMarkerEditor key={String(user?.id)+':'+editable.productId} productId={editable.productId} onDirtyChange={setDirty} onBusyChange={value=>{busy.current=value;}} onSaved={refreshCatalog}/></>}
    </Drawer></>;
}
export function CatalogSection({query='',quantities,onAdd,canBuy,kind='all',refresh=0,onEdit,canEdit,autoPaused=false,onDetailChange,authKey='',acceptDataset,onRefresh,purchasePending=false,showUnavailable,onSales,merchantId,enabled=true,onMarkedScope,onNavigation}:Props & {enabled?:boolean;onMarkedScope?:(count:number)=>void;kind?:'all'|'marked';refresh?:number;authKey?:string;acceptDataset?:(token:string)=>boolean;onRefresh?:()=>void;onEdit?:(entry:CatalogIdentity)=>void;canEdit?:(entry:CatalogIdentity)=>boolean;onDetailChange?:(kind:'all'|'marked',open:boolean)=>void}) {
  const {t,locale}=useI18n(),location=useLocation();
  const [params,setParams]=useSearchParams();
  const node=merchantId??selectedNode(location.search),scope=kind+':'+String(node??'all');
  const categoryKey='category',category=params.get(categoryKey)??'';
  const sort=params.get('sort')??'default',markedFirst=params.get('markedFirst')!=='false';
  const [attempt,setAttempt]=useState(0),[detailAttempt,setDetailAttempt]=useState(0);
  const viewportMode=location.pathname==='/products'&&kind==='all';
  const grid=useCatalogGridMetrics();
  // Other consumers retain their established pagination contract.
  const [batchSize]=useState<24|48>(()=>typeof window.matchMedia==='function'&&window.matchMedia('(min-width: 1920px)').matches?48:24);
  const identity=JSON.stringify([batchSize,location.pathname,scope,query,category,locale,refresh,attempt,authKey,sort,markedFirst]);
  const progressive=location.pathname==='/products'&&kind==='all'&&!category&&!query.trim()&&sort==='default';
  const activation=useSectionActivation(identity);
  const paged=useBrowsePages<ProductBrowseCard>(identity,(page,revision)=>catalogBatch((serverPage,serverRevision)=>storefrontApi.productBrowse({page:serverPage,revision:serverRevision,merchantId:node,query,category,locale,marked:false,markedFirst,sort}),page,revision,batchSize),entry=>entry.productId,enabled&&!viewportMode&&!progressive&&activation.active&&node!==-1,acceptDataset,batchSize,autoPaused||!!params.get('product'));
  const windowed=useVisibleCatalog(identity,{merchantId:node,query,category,locale,marked:false,markedFirst,sort},enabled&&viewportMode&&activation.active&&node!==-1&&grid.metrics.columns>0,autoPaused||!!params.get('product'),grid.metrics.columns*3,acceptDataset);
  const rootSections=location.pathname==='/products'&&kind==='all'&&!!category&&!query.trim()&&sort==='default'&&!!paged.page?.shelves?.length&&paged.page.categories.some(c=>c.id===category&&!c.parentId);
  const continuous=viewportMode?windowed.continuous:progressive||rootSections;
  const incremental=useProgressiveCatalog(identity,{merchantId:node,locale,markedFirst,category,sections:true},enabled&&!viewportMode&&continuous&&activation.active&&node!==-1,autoPaused||!!params.get('product'),acceptDataset,rootSections?paged.page:undefined);
  const browse=viewportMode?windowed:progressive?{...incremental,items:[],next:()=>{},retry:()=>incremental.retry()}:paged;
  useEffect(()=>{if(kind==="all"&&typeof browse.page?.markedScopeTotal==="number")onMarkedScope?.(browse.page.markedScopeTotal);},[kind,browse.page?.markedScopeTotal,onMarkedScope]);
  const filtered=browse.items;
  const navigation=useRef<{scope:string;categories:NonNullable<typeof browse.page>['categories']}>({scope:'',categories:[]});
  if(navigation.current.scope!==scope)navigation.current={scope,categories:[]};
  if(browse.page)navigation.current.categories=browse.page.categories;
  const navigationCategories=navigation.current.categories;
  useEffect(()=>{onNavigation?.(navigationCategories);},[navigationCategories,onNavigation]);
  const shelves=(browse.page?.shelves??[]).map(s=>viewportMode?{...s,items:[...(windowed.rows[s.category]?.items.values()??[])]}:continuous?{...s,items:incremental.shelves[s.category]?.items??[]}:s);
  const shelfMode=viewportMode?continuous:continuous||!(location.pathname==='/products'&&kind==='all'&&!!category)&&!query.trim()&&sort==='default'&&(!!shelves.length||!browse.page&&(!category||navigation.current.categories.some(c=>c.id===category&&!c.parentId)));
  useShoppingScroll(!!browse.page,browse.busy,!viewportMode&&!shelfMode&&!!browse.page?.hasNext,browse.next);
  const visibleCards=viewportMode?windowed.visible:shelfMode?shelves.flatMap(s=>s.items):filtered;
  useEffect(()=>{const canonical=browse.page?.selectedCategory;if(canonical!==undefined&&canonical!==category){const next=new URLSearchParams(params);if(canonical)next.set('category',canonical);else next.delete('category');setParams(next,{replace:true});}},[browse.page?.selectedCategory,category]);
  const markers=Object.fromEntries(visibleCards.map(entry=>[entry.productId,entry.markers]));
  const state={markers};
  const ready=!!browse.page,detailId=kind==='all'?params.get('product')??undefined:undefined;
  const detailKey=JSON.stringify([identity,detailId,detailAttempt]);
  const [detail,setDetail]=useState<{key:string;item?:PublicCatalogEntry;markers?:ProductMarkerDefinition[];error:string;recoverable?:boolean}>({key:'',error:''});
  useEffect(()=>{if(!detailId||node===-1)return;let active=true;setDetail({key:detailKey,error:''});void storefrontApi.productDetail(detailId,node).then(result=>{if(active){if(result.item.productId!==detailId)throw Error('browse.invalid');setDetail({key:detailKey,item:result.item,markers:result.markers,error:''});}}).catch(error=>{if(active)setDetail({key:detailKey,error:error.message,recoverable:isRecoverableReadError(error)});});return()=>{active=false;};},[detailKey]);
  useReadRecovery(()=>setDetailAttempt(value=>value+1),detail.key===detailKey&&!!detail.recoverable,JSON.stringify([identity,detailId]));
  const opened=detail.key===detailKey?detail.item:undefined;
  useEffect(()=>{onDetailChange?.(kind,!!detailId);return()=>onDetailChange?.(kind,false);},[kind,!!detailId,onDetailChange]);
  const revealPaused=autoPaused||!!detailId||shelfMode||viewportMode;
  const sentinel=useNextBrowsePage(identity,!!browse.page?.hasNext&&!browse.busy&&!browse.error,revealPaused,browse.next);
  const ids=[...new Set([...visibleCards.map(entry=>entry.productId),...(opened?[opened.productId]:[])])];
  const sales=useBoundedSales(ids,identity,onSales);
  const sale=opened?sales.quotes[opened.productId]:undefined;
  const pricePending=(id:string)=>!sales.done.has(id)||purchasePending;
  function reload(){if(onRefresh)onRefresh();else setAttempt(value=>value+1);}
  function openDetail(productId:string){onDetailChange?.(kind,true);const next=new URLSearchParams(params);next.set('product',productId);next.set('productSection',kind);setParams(next);}
  function closeDetail(){onDetailChange?.(kind,false);const next=new URLSearchParams(params);next.delete('product');next.delete('productSection');setParams(next);}
  const shortcutScroll = useRef(new Map<string,number>());
  const overview = location.pathname === '/products' && kind === 'all' && !category && !query.trim();
  const dockMode = location.pathname === '/products' && kind === 'all' && !query.trim();
  const shortcutRoots = dockMode ? navigationCategories.filter(c=>c.id.startsWith('shop-')&&!c.parentId&&c.count>0) : [];
  const currentCategory=navigationCategories.find(c=>c.id===category);
  const selectedRoot=currentCategory?.parentId??category;
  const selectedLeaf=location.pathname==='/products'&&!!currentCategory?.parentId;
  useEffect(()=>{
    const section=activation.element.current;if(!section||!ready)return;
    const header=section.closest('.storefront')?.querySelector<HTMLElement>('.store-header, .mobile-shopping-header');
    const surface=section.querySelector<HTMLElement>('.catalog-dock-surface');
    const measure=()=>section.style.setProperty('--category-section-top',`${(header?.getBoundingClientRect().height??0)+(surface?.getBoundingClientRect().height??0)}px`);
    const observer=new ResizeObserver(measure);if(header)observer.observe(header);if(surface)observer.observe(surface);measure();
    return()=>observer.disconnect();
  },[ready,dockMode,identity]);
  function categoryParams(value:string) {
    const next=new URLSearchParams(params);next.delete('item');next.delete('product');next.delete('productSection');
    if(value)next.set(categoryKey,value);else next.delete(categoryKey);
    return next;
  }
  function choose(value:string) {
    if(value!==category)setParams(categoryParams(value));
  }
  function changeSort(value:string){const next=new URLSearchParams(params);if(value==='default')next.delete('sort');else next.set('sort',value);setParams(next);}
  function changeMarkedFirst(value:boolean){const next=new URLSearchParams(params);if(value)next.delete('markedFirst');else next.set('markedFirst','false');setParams(next);}
  function sourceNote(text:ReturnType<typeof catalogText>) {
    return text.fallback?<small className="catalog-source">{t('catalog.source_language',{language:text.language??''})}</small>:null;
  }
  function management(entry:CatalogIdentity){return canEdit?.(entry)?<div className="marker-product-actions" data-card-action role="group" aria-label={t('marker.actions')+': '+catalogText(entry.name,locale).value}><span>{t('marker.actions')}</span><Button className="marker-product-trigger" onClick={()=>onEdit?.(entry)} aria-label={t('marker.set')+': '+catalogText(entry.name,locale).value}>{t('marker.set')}</Button></div>:null;}
  const detailName=opened?catalogText(opened.name,locale):undefined;
  const specification=opened?catalogText(opened.specification,locale):undefined;
  const content=useMemo(()=>opened?productDetailContent(opened,locale):undefined,[opened,locale]);
  const originalDescription=opened?catalogText(opened.description,locale):undefined;
  const mainReference=opened?selectReferenceOffers(opened).main:undefined;
  const descriptionValue=content?.description||(mainReference?recommendationText(mainReference.facts,locale).description:'')||'';
  const description=content&&originalDescription?{...originalDescription,value:descriptionValue,language:descriptionValue===originalDescription.value?originalDescription.language:undefined,fallback:descriptionValue===originalDescription.value&&originalDescription.fallback}:undefined;
  function renderCard(entry:ProductBrowseCard,index:number,eager=index<2){
        const name=catalogText(entry.name,locale);
        const product=sales.quotes[entry.productId],pending=pricePending(entry.productId),buyable=!pending&&!!product&&canBuy(product);
        const japanese=entry.name['ja-JP']?.trim();
        return <CompactProductCard key={entry.productId} productId={entry.productId} name={name.value} originalName={japanese&&japanese!==name.value.trim()?entry.name['ja-JP']:undefined} language={name.language} brand={entry.brand} itemNumber={entry.itemNumber} image={entry.image?.url} imagePending={entry.rapidListingImagePending} rating={entry.rating} quote={product} reference={entry.reference} pending={pending} eager={eager} onOpen={()=>openDetail(entry.productId)} overlay={<><ProductMarkerBadges markers={state.markers[entry.productId]??entry.markers} promotionPrices={selectedOfferSource(product,pending,entry.reference?.priceChange)} overlay/><ReservationAdd showUnavailable={showUnavailable} allowed={buyable} quote={product} name={name.value} count={quantities[entry.productId]} onAdd={()=>{if(product&&buyable)onAdd(product);}}/></>} actions={management(entry)}/>;

  }
  const sortControls=<div className="catalog-sort-controls"><ProductSort value={sort} onChange={changeSort}/><button type="button" className="marked-first-toggle" aria-pressed={markedFirst} onClick={()=>changeMarkedFirst(!markedFirst)}>{t('marker.priority')}</button></div>;
  const mobileHome=showUnavailable&&params.get('view')==='home';
  const catalogTitle=mobileHome?'mobile.home':showUnavailable?'mobile.browse':'store.catalog';
  const heading=<header className="catalog-master-heading">{kind==='marked'?<h2>{t('marker.featured')}</h2>:<h1>{t(catalogTitle)}</h1>}{ready&&<span role="status">{t('catalog.result_count',{shown:new Set(visibleCards.map(c=>c.productId)).size,total:browse.page!.matchedTotal})}</span>}{!dockMode&&sortControls}</header>;
  const hideMarked=kind==='marked'&&ready&&!browse.error&&browse.page?.markedScopeTotal===0;
  return <>{!hideMarked&&<section ref={activation.element} className={`recommendations rec-public public-product-catalog ${shelfMode?"shopping-overview":"shopping-results"}${overview ? " catalog-home" : ""}`} aria-label={t(kind==='marked'?'marker.featured':catalogTitle)} aria-busy={browse.busy}>
    {viewportMode&&<div className="catalog-master-grid catalog-grid-probe" ref={grid.probe} aria-hidden="true"/>}
    {dockMode?<CatalogDock heading={heading} hasNavigation={!!shortcutRoots.length}>
      {!!shortcutRoots.length&&<CategoryShortcuts key={location.key} categories={shortcutRoots} selectedId={selectedRoot} overviewHref={'/products?'+categoryParams('').toString()}
        toCategory={id=>'/products?'+categoryParams(id).toString()} initialScroll={shortcutScroll.current.get(location.key)} saveScroll={offset=>{shortcutScroll.current.set(location.key,offset);}}/>}
    </CatalogDock>:heading}
    <BrowseError error={node===-1?'browse.invalid':browse.error} changed={browse.changed} retry={browse.retry} refresh={reload}/>
    {sales.error&&<BrowseError error={sales.error} retry={sales.retry} refresh={sales.retry}/>}
    {(category || query.trim()) && <ShoppingNavigation categories={navigationCategories} category={category} onChoose={choose} hideCurrent={selectedLeaf}/>}
    {dockMode&&!(mobileHome&&overview)&&sortControls}
    {!ready?(browse.error||node===-1?null:<div className="catalog-progress" role="status"><Spin/><span>{t('browse.loading')}</span></div>):<>
      {shelfMode?<div className="shopping-shelves">{shelves.map((shelf,shelfIndex)=>{
       const facet=navigationCategories.find(c=>c.id===shelf.category),root=facet?.parentId?navigationCategories.find(c=>c.id===facet.parentId):undefined;
       const previous=navigationCategories.find(c=>c.id===shelves[shelfIndex-1]?.category);
       const showRoot=continuous&&!category&&root&&root.id!==(previous?.parentId??previous?.id);
       const current=viewportMode?windowed.rows[shelf.category]:incremental.shelves[shelf.category];
       return <div key={shelf.category} className="shopping-section-group">
        {showRoot&&<h2 className="shopping-root-heading">{localizedContent(root.name,locale)}</h2>}
        <ProgressiveShelf identity={identity} category={shelf.category} progressive={continuous&&!viewportMode} activate={incremental.activate} secondary={continuous&&!!facet?.parentId}>
         <header className={continuous&&facet?.parentId?'shopping-section-heading':undefined}>
          {continuous&&facet?.parentId?<h3><CategoryImage src={facet.imageUrl} className="shopping-section-image" priority={false}/>{localizedContent(facet.name,locale)}</h3>:<h2>{shelf.category==='__unclassified'?t('class.unclassified'):localizedContent(facet?.name??{},locale)}</h2>}
          <button type="button" onClick={()=>choose(shelf.category)}>{t('shopping.view_all')} <span aria-hidden>→</span></button>
         </header>
         {continuous&&current?.error&&<BrowseError error={current.error} changed={viewportMode?windowed.changed:incremental.changed} retry={()=>viewportMode?windowed.retry(shelf.category):incremental.retry(shelf.category)} refresh={reload}/>}
         {viewportMode?<ViewportProductGrid identity={identity} section={shelf.category} revision={browse.page!.revision} rows={windowed.rows[shelf.category]} metrics={grid.metrics} ensure={windowed.ensure} renderCard={renderCard} paused={autoPaused||!!detailId}/>:continuous&&!(current as {loaded?:boolean})?.loaded?<div className="catalog-progress shelf-progress" role="status" aria-label={t('browse.loading')}><Spin/><span>{t('browse.loading')}</span></div>:<div className={'catalog-master-grid'+(continuous?'':' shopping-shelf-track')}>{shelf.items.map((entry,index)=>renderCard(entry,index,shelfIndex===0&&index<2))}</div>}
         {!viewportMode&&continuous&&(current as {loaded?:boolean})?.loaded&&shelf.items.length<shelf.total&&<SectionContinuation identity={identity+':'+shelf.category+':'+shelf.items.length} paused={autoPaused||!!detailId||incremental.changed||!!current.error} busy={current.busy} next={()=>incremental.next(shelf.category)} shown={shelf.items.length} total={shelf.total}/>}
        </ProgressiveShelf>
       </div>;
      })}</div>:<section className={selectedLeaf?'shopping-selected-section':undefined}>
       {selectedLeaf&&<header className="shopping-section-heading"><h2 aria-current="page"><CategoryImage src={currentCategory.imageUrl} className="shopping-section-image" priority={false}/>{localizedContent(currentCategory.name,locale)}</h2></header>}
       {viewportMode&&browse.page!.matchedTotal>0?<><BrowseError error={windowed.rows['']?.error??''} changed={windowed.changed} retry={()=>windowed.retry('')} refresh={reload}/><ViewportProductGrid identity={identity} section="" revision={browse.page!.revision} rows={windowed.rows['']} metrics={grid.metrics} ensure={windowed.ensure} renderCard={renderCard} paused={autoPaused||!!detailId}/></>:filtered.length?<div className="catalog-master-grid">{filtered.map((entry,index)=>renderCard(entry,index))}</div>:kind==='marked'?<div className="catalog-marked-empty" role="status"><p>{t(query||category?'store.no_matches':'marker.empty')}</p>{(query||category)&&<Button onClick={()=>{const next=new URLSearchParams(params);next.delete(categoryKey);next.delete('query');setParams(next);}}>{t('class.all')}</Button>}</div>:<Empty description={t(query||category?'store.no_matches':'catalog.empty')}>{category&&<Button onClick={()=>choose('')}>{t('class.all')}</Button>}</Empty>}
       {!viewportMode&&browse.page?.hasNext&&<div className="feed-loader" ref={sentinel}><Button loading={browse.busy} disabled={revealPaused||browse.changed||!!browse.error} onClick={browse.next}>{t('store.load_more')} ({filtered.length}/{browse.page.matchedTotal})</Button></div>}
      </section>}
    </>}
    </section>}
    <Drawer className="rec-product-detail catalog-master-detail consumer-detail-drawer" title={opened?<ProductDetailCode value={opened.itemNumber}/>:t('store.details')} width="min(1120px,100vw)" open={!!detailId} onClose={closeDetail}>
      {detailId&&!opened&&(detail.error?<BrowseError error={detail.error} retry={()=>setDetailAttempt(value=>value+1)} refresh={reload}/>:<Spin/>)}
      {opened&&detailName&&description&&<ConsumerDetail media={<RecommendationImageViewer progressive consumer key={opened.productId} pictures={opened.gallery} name={detailName.value} pendingCopy={opened.rapidListingImagePending?t('quickPublish.storefrontImagePending'):undefined}/>}>
        <ProductMarkerBadges markers={detail.markers??[]} promotionPrices={selectedOfferSource(sale,pricePending(opened.productId),opened.referencePrices?.[0]??mainReference?.facts.priceChange)}/>
        {management(opened)}
        <ProductBrand brand={opened.brand}/><h1 lang={detailName.language}><span className="rec-name-local">{detailName.value||t('rec.not_stated')}</span>{locale!=='ja-JP'&&opened.name['ja-JP']&&opened.name['ja-JP']!==detailName.value&&<span className="rec-name-original" lang="ja">（{opened.name['ja-JP']}）</span>}</h1>{sourceNote(detailName)}
        <ProductDetailSpecs model={content?.model} packaging={content?.packaging} specification={specification?.value} specificationLanguage={specification?.language}/>
        {sale&&!pricePending(opened.productId)&&<SellingPrice product={sale}/>}
        {content&&<CatalogReferenceHistory entry={opened}/> }
        {description.value&&<section><h2>{t('detail.description')}</h2>{sourceNote(description)}<div lang={description.language}>{description.value.split('\n').map((line,index)=><p key={index}>{line}</p>)}</div></section>}
        <Button type="primary" size="large" block icon={<PlusOutlined aria-hidden/>} disabled={pricePending(opened.productId)||!sale||!canBuy(sale)} onClick={()=>{if(sale&&!pricePending(opened.productId)&&canBuy(sale))onAdd(sale);}}>{t(pricePending(opened.productId)?'browse.sales_pending':sale&&canBuy(sale)?'store.add_cart':'catalog.not_available')}</Button>
      </ConsumerDetail>}
    </Drawer>
  </>;
}

function ProgressiveShelf({identity,category,progressive,activate,children,secondary=false}:{identity:string;category:string;progressive:boolean;activate:(category:string)=>void;children:React.ReactNode;secondary?:boolean}){
 const activation=useSectionActivation(identity+':'+category);
 const callback=useRef(activate);callback.current=activate;
 useEffect(()=>{if(progressive&&activation.active)callback.current(category);},[identity,category,progressive,activation.active]);
 return <section ref={activation.element} className={"shopping-shelf"+(secondary?" shopping-secondary-section":"")} data-shelf-category={category}>{children}</section>;
}

function SectionContinuation({identity,paused,busy,next,shown,total}:{identity:string;paused:boolean;busy:boolean;next:()=>void;shown:number;total:number}){
 const {t}=useI18n();
 const sentinel=useNextBrowsePage(identity,!busy,paused,next);
 return <div className="feed-loader section-continuation" ref={sentinel}><Button loading={busy} disabled={paused} onClick={next}>{t('store.load_more')} ({shown}/{total})</Button></div>;
}
