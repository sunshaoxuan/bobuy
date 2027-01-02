import ProductBasisFields,{basisError} from '../components/ProductBasisFields';
import type {ProductBasis} from '../api';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Table, Alert, Spin,
  Input,
  InputNumber,
  Button,
  Space,
  Typography,
  Tag,
  message,
  notification,
  Breadcrumb,
  Card,
  Drawer,
  Tooltip,Modal,
  Form,
  Grid,
  Select,
  Radio,
  Tabs,
  Row,
  Col,
  Checkbox
  ,Segmented
} from 'antd';
import {
  PlusOutlined,TagsOutlined,
  SaveOutlined,
  DeleteOutlined,
  InboxOutlined,
  EditOutlined,
  SearchOutlined,
  DollarOutlined,
  DatabaseOutlined,
  CameraOutlined,PictureOutlined
} from '@ant-design/icons';
import { useI18n } from '../i18n';
import L10nInput, { type L10nValues } from '../components/L10nInput';
import MediaGallery, { type MediaItem } from '../components/MediaGallery';
import CostcoOnboardingPanel from '../components/CostcoOnboardingPanel';
import {ProductBrand} from '../components/ProductMetadata';
import ProductCatalogPanel from '../components/ProductCatalogPanel';
import {CategoryTreeMultiPicker} from '../components/CategoryTreePicker';
import ProductPricingPanel from '../components/ProductPricingPanel';
import ProductMarkerEditor from '../components/ProductMarkerEditor';
import { api, categoryTreeApi, merchantArchivePageSize, type MerchantArchiveRow, type CategoryTreeNode, type MobileProductResponse, type CategoryAttributeTemplateField, type MobileCategory, type MobileSupplier, type AiOnboardingSuggestion } from '../api';
import './productRecords.css';
import {ProductStars} from '../components/ProductRating';
import CardPrice from '../components/CardPrice';
import {ProductCartBulkAction, ProductCartSwitch} from './ProductCartAvailability';

const { Title, Text } = Typography;

interface StockItem {
  cartEnabled?: boolean;
  createRequestId?:string;
  categoryNodeId?:string|null;
  categoryNodeIds?:string[];
  categoryRevision?:number;
  visibilityStatus?: string;
  catalogDriven?:boolean;
  key: string;
  name: string;
  nameL10n?: L10nValues;
  category: string;
  categoryPath?: string;
  price: number;
  merchantBasis?:ProductBasis;
  actualSale?:MerchantArchiveRow["currentRegular"];
  mediaCount?:number;
  rating?:number|null;
  specification?:string;
  stock: number;
  unit: string;
  description?: string;
  descriptionL10n?: L10nValues;
  brand?: string;
  specificationL10n?: L10nValues;
  sku?: string;
  mediaGallery?: MediaItem[];
  dynamicAttributes?: Record<string, string | number>;
  merchantSkus?: Record<string, string>;
  storageCondition?: 'AMBIENT' | 'CHILLED';
  orderMethod?: 'PRE_ORDER' | 'DIRECT_BUY';
  priceTiers?: { tierName: string; price: number; currency: string; agentOnly: boolean }[];
  isNew?: boolean;
  suggestion?: AiOnboardingSuggestion;
}

function stockItemFromArchive(row: MerchantArchiveRow): StockItem {
  return {
    key: row.id, name: row.name, sku: row.itemNumber ?? undefined, brand: row.brand ?? undefined,
    cartEnabled: row.cartEnabled,
    category: row.categoryId ?? '', categoryPath: row.categoryPath ?? undefined,
    catalogDriven: row.catalogDriven, visibilityStatus: row.privateDraft ? 'DRAFTER_ONLY' : 'PUBLIC',
    stock: 0, price: 0, unit: 'pc', actualSale: row.currentRegular, rating: row.rating,
    mediaCount: row.mediaCount, specification: row.specification ?? undefined,
    dynamicAttributes: normalizeStructuredAttributes({netContent:row.netContent,packSize:row.packSize}),
    mediaGallery: row.image ? [{id:row.id,url:row.image,type:'image'}] : []
  };
}

export function stockItemFromResponse(res:MobileProductResponse):StockItem {
  return {
        key: res.product.id,
        cartEnabled: res.product.cartEnabled,
        visibilityStatus:res.product.visibilityStatus,
        catalogDriven:!!(res.product as unknown as {catalogData?:unknown}).catalogData,
        name: res.displayName,
        nameL10n: res.product.name,
        categoryPath: res.categoryPath,
        category: res.product.categoryId || '',
        price: res.product.basePrice,
        merchantBasis:res.merchantBasis??undefined,
        actualSale:res.currentRegular??undefined,
        stock: 0, // Placeholder
        unit: 'pc',
        description: res.displayDescription,
        descriptionL10n: res.product.description,
        brand: res.product.brand,
        specificationL10n:(res.product as unknown as {catalogData?:{specification?:L10nValues}}).catalogData?.specification,
        sku: res.product.itemNumber,
        mediaGallery: res.product.mediaGallery?.map((m, i) => ({
          id: `${res.product.id}-${i}`,
          url: m.url,
          type: m.type?.toLowerCase()==='video'?'video':'image',
          title: m.title,
          visible: m.visible
        })) || [],
        priceTiers: res.product.priceTiers || [],
        dynamicAttributes: normalizeStructuredAttributes(res.product.attributes),
        merchantSkus:res.product.merchantSkus,
        storageCondition:res.product.storageCondition,
        orderMethod:res.product.orderMethod,
        isNew: false
        };
}

type MerchantSkuEntry = {
  merchant?: string;
  sku?: string;
};

type ReconcileResponse = {
  reconciledQuantity?: number;
  reconciledTripId?: number;
  allocatedBusinessIds?: string[];
};

const AUTOSAVE_DELAY_MS = 500;
const MOBILE_DRAWER_HEIGHT = '82vh';
const MOBILE_TOOLBAR_COMPACT_SCROLL_THRESHOLD = 24;
const MOBILE_DYNAMIC_GUTTER = 16;
const DESKTOP_DYNAMIC_GUTTER = 8;
const DEFAULT_STOCK_THUMBNAIL = 'data:image/svg+xml,'+encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 160 160"><rect width="160" height="160" fill="#f5f5f3"/><path d="M48 48h64v64H48zM48 96l20-20 16 16 12-12 16 16" fill="none" stroke="#999" stroke-width="3"/></svg>');

const PRICE_FRACTION_DIGITS = 2;
const MOBILE_BOTTOM_PADDING = '7rem';
const DESKTOP_BOTTOM_PADDING = '5rem';
const normalizeTokens = (value: string) => value.toLowerCase().split(/[^a-z0-9\u4e00-\u9fa5]+/i).filter(Boolean);

const matchesByName = (input: string, candidate: string) => {
  const normalizedInput = input.trim().toLowerCase();
  const normalizedCandidate = candidate.trim().toLowerCase();
  if (!normalizedInput || !normalizedCandidate) {
    return false;
  }
  if (normalizedInput === normalizedCandidate || normalizedInput.includes(normalizedCandidate)) {
    return true;
  }
  const inputTokens = normalizeTokens(normalizedInput);
  const candidateTokens = normalizeTokens(normalizedCandidate);
  return candidateTokens.every((token) => inputTokens.includes(token));
};

const resolveCategoryTemplate = (categoryInput: string | undefined, categories: MobileCategory[]): CategoryAttributeTemplateField[] => {
  if (!categoryInput) {
    return [];
  }
  const normalized = categoryInput.trim().toLowerCase();
  const matchedCategory = categories.find((category) => {
    if (category.id.toLowerCase() === normalized) {
      return true;
    }
    return Object.values(category.name ?? {}).some((name) => matchesByName(normalized, name));
  });
  return matchedCategory?.attributeTemplate ?? [];
};

const mapMerchantSkusToEntries = (merchantSkus?: Record<string, string>): MerchantSkuEntry[] => {
  if (!merchantSkus) {
    return [];
  }
  return Object.entries(merchantSkus).map(([merchant, sku]) => ({ merchant, sku }));
};

const mapEntriesToMerchantSkus = (entries?: MerchantSkuEntry[]): Record<string, string> => {
  if (!entries) {
    return {};
  }
  return entries.reduce<Record<string, string>>((acc, entry) => {
    const merchant = entry.merchant?.trim();
    const sku = entry.sku?.trim();
    if (merchant && sku) {
      acc[merchant] = sku;
    }
    return acc;
  }, {});
};

const getFieldLabel = (field: CategoryAttributeTemplateField, translate: (key: string) => string) => {
  if (field.labelKey) {
    const label=translate(field.labelKey);
    if(label!==field.labelKey)return label;
  }
  return field.label || translate('stock.item.category');
};

const CATEGORY_FIELD_TYPE_OPTIONS: readonly CategoryAttributeTemplateField['type'][] = ['text', 'number', 'select'];

const normalizeStructuredAttributes = (attributes?: Record<string, string | number | undefined | null>): Record<string, string> =>
  Object.entries(attributes ?? {}).reduce<Record<string, string>>((acc, [key, value]) => {
    if (value === undefined || value === null) {
      return acc;
    }
    const normalized = String(value).trim();
    if (!normalized) {
      return acc;
    }
    acc[key] = normalized;
    return acc;
  }, {});

const isValidCategoryFieldType = (value: string): value is CategoryAttributeTemplateField['type'] =>
  CATEGORY_FIELD_TYPE_OPTIONS.includes(value as CategoryAttributeTemplateField['type']);

const normalizeCategoryTemplate = (template: any[] | undefined): CategoryAttributeTemplateField[] => {
  if (!Array.isArray(template)) return [];
  return template
    .filter(f => f && f.key && f.type)
    .map(f => ({
      key: f.key,
      type: f.type,
      labelKey: f.labelKey,
      label: f.label,
      options: Array.isArray(f.options) ? f.options : undefined
    }));
};

const normalizeCategories = (categories: MobileCategory[]): MobileCategory[] =>
  categories?.map(category => ({
    ...category,
    attributeTemplate: normalizeCategoryTemplate(category.attributeTemplate)
  })) || [];

export default function StockMaster({
  embedded = false, refreshKey = 0, onDeleted, quickPublishMerchantSubject,
}: {
  embedded?: boolean;
  refreshKey?: number;
  onDeleted?: () => void;
  quickPublishMerchantSubject?: number;
} = {}) {
  const { t, locale } = useI18n();
  const [categories, setCategories] = useState<MobileCategory[]>([]);
  const [suppliers, setSuppliers] = useState<MobileSupplier[]>([]);
  const [searchText, setSearchText] = useState('');
  const [page, setPage] = useState(0);
  const [total,setTotal] = useState(0);
  const [listBusy,setListBusy] = useState(true);
  const [listFailed,setListFailed] = useState(false);
  const [revision,setRevision] = useState(0);
  const listRequest=useRef(0), detailRequest=useRef(0);
  const refreshArchive=useCallback(()=>{listRequest.current++;setRevision(value=>value+1);},[]);
  const searchChanged=(value:string)=>{
    listRequest.current++;
    setSearchText(value);
    setPage(0);
  };
  const [createTree,setCreateTree]=useState<CategoryTreeNode[]>([]);
  const savingKeys=useRef(new Set<string>());
  const [recordView,setRecordView]=useState<'gallery'|'manage'>(embedded?'gallery':'manage');
  const [toolbarCompact, setToolbarCompact] = useState(false);
  const [isDrawerVisible, setIsDrawerVisible] = useState(false);
  const [isQuickAddVisible, setIsQuickAddVisible] = useState(false);
  const [numberEntryTarget,setNumberEntryTarget]=useState<HTMLDivElement|null>(null);
  const [photoQueueTarget, setPhotoQueueTarget] = useState<HTMLDivElement|null>(null);
  const [editingItem, setEditingItem] = useState<StockItem | null>(null);
  const [syncStatus, setSyncStatus] = useState<'idle' | 'saving' | 'saved'>('idle');
  const [activeTabKey, setActiveTabKey] = useState<string>('basic');
  const [form] = Form.useForm();
  const [currencies,setCurrencies]=useState<Record<string,number>>({});
  useEffect(()=>{void api.productBasisOptions?.().then(setCurrencies).catch(()=>setCurrencies({}));},[]);
  const basisEnabled=Object.keys(currencies).length>0;
  const screens = Grid.useBreakpoint();
  const isMobile = screens.md === false;
  const autosaveTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const isDrawerOpenRef = useRef(false);
  const watchedCategory = Form.useWatch('category', form);
  const activeCategoryAttributes = useMemo(
    () => resolveCategoryTemplate(watchedCategory, categories),
    [watchedCategory, categories]
  );

  useEffect(() => {
    let cancelled = false;
    api.stockCategories().then((result) => {
      if (cancelled) {
        return;
      }
      setCategories(normalizeCategories(result));
    });
    api.suppliers().then((result) => {
      if (cancelled) {
        return;
      }
      setSuppliers(result);
    });
    return () => {
      cancelled = true;
    };
  }, []);

  const clearAutosaveTimer = () => {
    if (autosaveTimerRef.current) {
      clearTimeout(autosaveTimerRef.current);
      autosaveTimerRef.current = null;
    }
  };

  useEffect(() => {
    isDrawerOpenRef.current = isDrawerVisible;
  }, [isDrawerVisible]);

  useEffect(() => {
    if (!isMobile) {
      setToolbarCompact(false);
      return;
    }
    const onScroll = () => setToolbarCompact(window.scrollY > MOBILE_TOOLBAR_COMPACT_SCROLL_THRESHOLD);
    onScroll();
    window.addEventListener('scroll', onScroll, { passive: true });
    return () => window.removeEventListener('scroll', onScroll);
  }, [isMobile]);

  const [dataSource, setDataSource] = useState<StockItem[]>([]);
  const [allCartEnabled, setAllCartEnabled] = useState(false);
  const updateCartAvailability = (ids: string[], cartEnabled: boolean) => {
    const changed = new Set(ids);
    setDataSource(rows => rows.map(row => changed.has(row.key) ? {...row, cartEnabled} : row));
  };
  const renderCartSwitch = (item: StockItem, name = item.name) =>
    <ProductCartSwitch id={item.key} name={name} enabled={item.isNew ? undefined : item.cartEnabled}
      onChange={(ids, enabled) => {
        updateCartAvailability(ids, enabled);
        if (!enabled) setAllCartEnabled(false);
      }} />;
  const [markerId,setMarkerId]=useState<string>(),[markerDirty,setMarkerDirty]=useState(false),[markerBusy,setMarkerBusy]=useState(false);
  const openMarkers=(id:string)=>{setMarkerDirty(false);setMarkerBusy(false);setMarkerId(id);};
  const closeMarkers=()=>{if(markerBusy)return;if(markerDirty)Modal.confirm({title:t('marker.discard'),onOk:()=>setMarkerId(undefined)});else setMarkerId(undefined);};
  const [catalogId,setCatalogId]=useState<string|undefined>(()=>new URLSearchParams(window.location.search).get('product')||undefined);
  const [pricingId,setPricingId]=useState<string>();

  useEffect(() => {
    const ticket=++listRequest.current, controller=new AbortController();
    setListBusy(true);
    setListFailed(false);
    const load=async()=>{
      try {
        const result=await api.merchantArchive(page,searchText,controller.signal);
        if(ticket!==listRequest.current)return;
        const lastPage=Math.max(0,Math.ceil(result.total/merchantArchivePageSize)-1);
        if(page>lastPage){setPage(lastPage);return;}
        setTotal(result.total);
        setAllCartEnabled(result.allCartEnabled === true);
        setDataSource(prior=>[...result.rows.map(stockItemFromArchive),...prior.filter(row=>row.isNew)]);
      } catch {
        if(ticket===listRequest.current)setListFailed(true);
      } finally {
        if(ticket===listRequest.current)setListBusy(false);
      }
    };
    const timer=searchText ? setTimeout(()=>void load(),180) : undefined;
    if(timer===undefined)void load();
    return ()=>{listRequest.current++;controller.abort();clearTimeout(timer);};
  },[page,searchText,locale,revision,refreshKey]);

  useEffect(()=>()=>{detailRequest.current++;},[]);
  const pickArchiveProduct=useCallback(async(query:string,signal:AbortSignal)=>{
    const result=await api.merchantArchive(0,query,signal);
    return result.rows.map(row=>({key:row.id,name:row.name}));
  },[]);

  const getLocalizedFallback = (values?: L10nValues, fallback?: string) => {
    if (!values) {
      return fallback ?? '';
    }
    return values[locale] || values['zh-CN'] || values['ja-JP'] || values['en-US'] || Object.values(values).find(Boolean) || fallback || '';
  };

  const formatPrice = useMemo(
    () =>
      new Intl.NumberFormat(locale, {
        style: 'currency',
        currency: 'JPY',
        minimumFractionDigits: PRICE_FRACTION_DIGITS,
        maximumFractionDigits: PRICE_FRACTION_DIGITS
      }),
    [locale]
  );

  const getStockThumbnail = (item: StockItem): string => item.mediaGallery?.find((media) => media.type === 'image')?.url ?? DEFAULT_STOCK_THUMBNAIL;

  const requestTranslationSuggestion = async (sourceText: string, _sourceLocale: string, targetLocale: string) => {
    if (!sourceText.trim()) {
      return '';
    }
    try {
      const result = await api.translate(sourceText, targetLocale);
      return result.translatedText;
    } catch {
      return `[Fallback] ${sourceText}`;
    }
  };

  const handleAddRow = () => {
    setRecordView('manage');
    const newData: StockItem = {
      key: crypto.randomUUID(),
      createRequestId: crypto.randomUUID(),
      categoryNodeId:null,
      categoryNodeIds:[],
      name: '',
      category: '',
      price: 0,
      stock: 0,
      unit: 'pc',
      isNew: true
    };
    setDataSource(prior=>[...prior,newData]);
    openDrawer(newData);
    void categoryTreeApi.list().then(setCreateTree).catch(error=>message.error(t('stock.msg.update_failed')));
  };

  const confirmDelete = (item: StockItem) => Modal.confirm({
    title:t('catalog.confirmDelete'),
    content:<div style={{overflowWrap:'anywhere'}}>{getLocalizedFallback(item.nameL10n,item.name)}
      {item.sku && <div>{t('stock.item.sku')} · {item.sku}</div>}</div>,
    okText:t('catalog.delete'),cancelText:t('common.cancel'),okButtonProps:{danger:true,style:{minHeight:44}},cancelButtonProps:{style:{minHeight:44}},
    autoFocusButton:'cancel',onOk:()=>handleDelete(item.key)
  });

  const handleDelete = async (key: string) => {
    try {
      await api.deleteProduct(key);
      setDataSource(prior=>prior.filter(item=>item.key!==key));
      refreshArchive();
      onDeleted?.();
      message.success(t('stock.msg.deleted'));
    } catch (err) {
      console.error('Delete failed:', err);
      message.error(t('stock.msg.delete_failed'));
    }
  };

  const handleFieldChange = (key: string, field: keyof StockItem, value: any) => {
    const newData = [...dataSource];
    const index = newData.findIndex((item) => key === item.key);
    if (index > -1) {
      const updatedItem = { ...newData[index], [field]: value };
      newData[index] = updatedItem;
      setDataSource(newData);
      
      if(updatedItem.isNew)return;
      // Auto-save on table change
      clearAutosaveTimer();
      autosaveTimerRef.current = setTimeout(() => {
        syncItemToBackend(updatedItem);
      }, AUTOSAVE_DELAY_MS);
    }
  };

  const handleQuickAddSuccess = async (suggestion: AiOnboardingSuggestion) => {
    // 1. Immediately call backend to confirm/persist to prevent data loss
    const hide = message.loading(t('stock.master.publishing'), 0);
    try {
      const response = await api.onboardConfirm(suggestion) as any;
      const product = response.product;
      handleReconcileFeedback(response);

      // 2. Map the response (now with real DB ID) back to the UI
      const newItem: StockItem = {
        key: product.id,
        visibilityStatus:product.visibilityStatus,
        name: response.displayName,
        nameL10n: product.name,
        categoryPath: response.categoryPath,
        category: product.categoryId || '',
        price: product.basePrice,
        stock: 0,
        unit: 'pc',
        description: response.displayDescription,
        descriptionL10n: product.description,
        brand: product.brand,
        sku: product.itemNumber,
        // @ts-ignore
        mediaGallery: (product.mediaGallery?.map((m: any, i: number) => ({
           id: `${product.id}-${i}`,
           url: m.url,
           type: (m.type as 'image' | 'video') || 'image',
           title: m.title || {}
        })) || []) as MediaItem[],
        priceTiers: product.priceTiers || [],
        dynamicAttributes: normalizeStructuredAttributes(product.attributes),
        isNew: false // Mark as NOT new (already synced)
      };
      
      setDataSource([newItem, ...dataSource]);
      message.success(t('stock.msg.published'));
      
      // Open drawer for further refinement if needed
      openDrawer(newItem);
    } catch (err) {
      console.error('[Auto-save] Failed:', err);
      message.error(t('stock.master.publish_failed'));
      
      // Fallback: add to local state as 'New' so user can try again
      const fallbackItem: StockItem = {
        key: `suggest-${Date.now()}`,
        name: suggestion.name,
        category: suggestion.categoryId || '',
        price: suggestion.price || 0,
        stock: 0,
        unit: 'pc',
        description: suggestion.description,
        brand: suggestion.brand,
        sku: suggestion.itemNumber,
        // @ts-ignore
        mediaGallery: (suggestion.mediaGallery?.map((m: any, i: number) => ({
           id: `media-${i}`,
           url: m.url,
           type: (m.type as 'image' | 'video') || 'image',
           title: m.title || { 'zh-CN': '', 'ja-JP': '', 'en-US': '' },
           visible: true
        })) || []) as MediaItem[],
        priceTiers: suggestion.detectedPriceTiers || [],
        dynamicAttributes: normalizeStructuredAttributes(suggestion.attributes),
        isNew: true,
        suggestion: suggestion
      };
      setDataSource([fallbackItem, ...dataSource]);
      openDrawer(fallbackItem);
    } finally {
      hide();
      setIsQuickAddVisible(false);
    }
  };

  const syncItemToBackend = async (item: StockItem) => {
    if(savingKeys.current.has(item.key))return false;
    savingKeys.current.add(item.key);
    setSyncStatus('saving');
    try {
      if (item.isNew) { 
        const response = item.createRequestId ? await api.createProduct({
          merchantBasis:item.merchantBasis,requestId:item.createRequestId!,name:item.nameL10n,description:item.descriptionL10n,
          specification:item.specificationL10n,brand:item.brand,itemNumber:item.sku,
          categoryNodeId:item.categoryNodeId??null,categoryNodeIds:item.categoryNodeIds,attributes:normalizeStructuredAttributes(item.dynamicAttributes),
          merchantSkus:item.merchantSkus,storageCondition:item.storageCondition,orderMethod:item.orderMethod,
          priceTiers:item.priceTiers,
          mediaGallery:item.mediaGallery?.map(m=>({url:m.url,type:m.type.toUpperCase(),title:m.title,visible:m.visible!==false}))
        }) : await api.onboardConfirm({...item.suggestion!,name:item.name,description:item.description,
          itemNumber:item.sku,categoryId:item.category,brand:item.brand,price:item.price,
          attributes:normalizeStructuredAttributes(item.dynamicAttributes),detectedPriceTiers:item.priceTiers,
          storageCondition:item.storageCondition,orderMethod:item.orderMethod,
          mediaGallery:item.mediaGallery?.map(m=>({url:m.url,type:m.type,title:m.title,visible:m.visible!==false}))});
        if(!item.createRequestId)handleReconcileFeedback(response);
        if(!response.product?.id)throw new Error(t('stock.msg.update_failed'));
        const saved=stockItemFromResponse(response);
        if (item.createRequestId && item.categoryNodeIds !== undefined) {
          saved.categoryNodeId=item.categoryNodeId??null;saved.categoryNodeIds=item.categoryNodeIds;saved.categoryRevision=0;
        }
        setDataSource(prev=>prev.map(it=>it.key===item.key?saved:it));
        setEditingItem(previous=>previous?.key===item.key?saved:previous);
        setSyncStatus('saved');
      } else {
        // Existing products use the product patch API. Selling prices are
        // deliberately absent and are reviewed through productPricingApi.
        const response=await api.patchProduct(item.key,item.catalogDriven?{
          merchantBasis:item.merchantBasis,
          storageCondition:item.storageCondition,orderMethod:item.orderMethod,
          merchantSkus:item.merchantSkus,priceTiers:item.priceTiers,
          categoryNodeIds:item.categoryNodeIds,primaryCategoryNodeId:item.categoryNodeId??null,categoryRevision:item.categoryRevision
        }:{
          merchantBasis:item.merchantBasis,name:item.nameL10n,description:item.descriptionL10n,brand:item.brand,
          categoryId:item.category,itemNumber:item.sku,attributes:item.dynamicAttributes,
          mediaGallery:item.mediaGallery?.map(m=>({url:m.url,type:m.type.toUpperCase(),title:m.title,visible:m.visible !== false})),
          storageCondition:item.storageCondition,orderMethod:item.orderMethod,
          merchantSkus:item.merchantSkus,priceTiers:item.priceTiers,
          categoryNodeIds:item.categoryNodeIds,primaryCategoryNodeId:item.categoryNodeId??null,categoryRevision:item.categoryRevision
        });
        if(response?.merchantBasis){
          item.merchantBasis=response.merchantBasis;
          if(editingItem?.key===item.key)form.setFieldValue(['merchantBasis','revision'],response.merchantBasis.revision);
        }
        setSyncStatus('saved');
      }
      refreshArchive();
      return true;
    } catch (err) {
      console.error('[Sync] Failed:', err);
      setSyncStatus('idle');
      message.error(t('stock.msg.update_failed'));
      return false;
    } finally {
      savingKeys.current.delete(item.key);
    }
  };

  const hasReconciliationToNotify = (response: ReconcileResponse, ids: string[]) =>
    (response?.reconciledQuantity ?? 0) > 0 && ids.length > 0;

  const handleReconcileFeedback = (response: ReconcileResponse) => {
    const ids = response?.allocatedBusinessIds ?? [];
    if (!hasReconciliationToNotify(response, ids)) {
      return;
    }
    notification.success({
      message: `${t('procurement.reconcile_notice_prefix')} × ${ids.length}`
    });
    window.dispatchEvent(new CustomEvent('procurement:reconciled', { detail: { tripId: response.reconciledTripId } }));
  };

  const openDrawer = (record: StockItem, defaultTab?: string) => {
    const ticket=++detailRequest.current;
    setEditingItem(record);
    void categoryTreeApi.list().then(async tree=>{
      setCreateTree(tree);
      if(record.isNew||ticket!==detailRequest.current)return;
      const selected=await categoryTreeApi.product(record.key);
      if(!selected||ticket!==detailRequest.current)return;
      setEditingItem(current=>current?.key===record.key?{...current,categoryNodeId:selected.categoryNodeId,categoryNodeIds:selected.categoryNodeIds,categoryRevision:selected.revision}:current);
      form.setFieldsValue({categoryNodeId:selected.categoryNodeId,categoryNodeIds:selected.categoryNodeIds,categoryRevision:selected.revision});
    }).catch(error=>message.error(t('stock.msg.update_failed')));
    form.setFieldsValue({
      ...record,
      nameL10n: record.nameL10n ?? { 'zh-CN': record.name, 'ja-JP': record.name, 'en-US': record.name },
      descriptionL10n: record.descriptionL10n ?? { 'zh-CN': record.description ?? '', 'ja-JP': record.description ?? '', 'en-US': record.description ?? '' },
      mediaGallery: record.mediaGallery ?? [],
      dynamicAttributes: record.dynamicAttributes ?? {},
      merchantSkuEntries: mapMerchantSkusToEntries(record.merchantSkus)
    });
    setActiveTabKey(defaultTab ?? 'basic');
    setIsDrawerVisible(true);
    setSyncStatus('idle');
  };

  const openExistingDrawer=async(record:StockItem)=>{
    if(record.isNew){openDrawer(record);return;}
    const ticket=++detailRequest.current;
    try {
      const details=await api.product(record.key);
      if(ticket===detailRequest.current)openDrawer(stockItemFromResponse(details));
    } catch(error) {
      if(ticket===detailRequest.current)message.error(t('products.archive_failed'));
    }
  };

  const closeDrawer = () => {
    clearAutosaveTimer();
    setIsDrawerVisible(false);
    setEditingItem(null);
    setSyncStatus('idle');
    form.resetFields();
  };

  const saveEditingItem = async (values: Partial<StockItem>, options: { closeAfterSave: boolean; showMessage: boolean }) => {
    if (!editingItem) {
      return;
    }
    if(basisError(values.merchantBasis,currencies)){setSyncStatus('idle');return;}
    const currentItem = editingItem;
    if (!currentItem) return;
    const rawValues = values as Partial<StockItem> & { merchantSkuEntries?: MerchantSkuEntry[] };
    const { merchantSkuEntries, ...safeValues } = rawValues;
    // Existing selling prices are reviewed in ProductPricingPanel. Never send a
    // drawer value through AI onboarding as a base/reference-price mutation.
    if (!currentItem.isNew) safeValues.price = currentItem.price;
    else if (safeValues.price == null) safeValues.price = 0;
    if (safeValues.stock == null) safeValues.stock = 0;
    const merchantSkus = mapEntriesToMerchantSkus(merchantSkuEntries);
    const nextNameL10n: L10nValues = values.nameL10n ?? currentItem.nameL10n ?? {};
    const nextDescriptionL10n: L10nValues = values.descriptionL10n ?? currentItem.descriptionL10n ?? {};
    const updatedItem = {
      ...currentItem,
      ...safeValues,
      nameL10n: nextNameL10n,
      descriptionL10n: nextDescriptionL10n,
      name: getLocalizedFallback(nextNameL10n, currentItem.name),
      description: getLocalizedFallback(nextDescriptionL10n, currentItem.description),
      mediaGallery: values.mediaGallery ?? currentItem.mediaGallery ?? [],
      priceTiers: values.priceTiers ?? currentItem.priceTiers ?? [],
      dynamicAttributes: values.dynamicAttributes ?? currentItem.dynamicAttributes ?? {},
      merchantSkus
    };
    setDataSource(prior => prior.map(item => item.key === updatedItem.key ? updatedItem : item));
    if (!await syncItemToBackend(updatedItem)) {
      setDataSource(prior => prior.map(item => item.key === currentItem.key ? currentItem : item));
      return;
    }

    setEditingItem(current=>current?.key===updatedItem.key&&!updatedItem.isNew?updatedItem:current);
    if (options.showMessage) {
      message.success(t('stock.drawer.update_success'));
    }
    
    if (options.closeAfterSave) {
      closeDrawer();
    }
  };

  const handleDrawerSave = () => {
    form.validateFields().then((values) => {
      return saveEditingItem(values, { closeAfterSave: true, showMessage: true });
    }).catch(() => { /* Form renders validation errors and retains all input. */ });
  };

  const handleDrawerValuesChange = (_changedValues: Record<string, unknown>, _allValues: Record<string, unknown>) => {
    if (!isMobile || !editingItem || editingItem.isNew) {
      return;
    }
    setSyncStatus('saving');
    clearAutosaveTimer();
    autosaveTimerRef.current = setTimeout(() => {
      if (!isDrawerOpenRef.current) {
        clearAutosaveTimer();
        return;
      }
      saveEditingItem(form.getFieldsValue(true), { closeAfterSave: false, showMessage: false });
      clearAutosaveTimer();
    }, AUTOSAVE_DELAY_MS);
  };

  useEffect(() => {
    return () => {
      clearAutosaveTimer();
    };
  }, []);

  const filteredData=dataSource;
  const changePage=(next:number)=>{
    listRequest.current++;
    setPage(next);
  };

  const compactText = (value: React.ReactNode, label: string) => (
    <Tooltip title={label} trigger={['hover', 'focus']}>
      <span className="stock-compact-text" tabIndex={0}>{value}</span>
    </Tooltip>
  );
  const actionButton = (label: string, icon: React.ReactNode, props: React.ComponentProps<typeof Button>) => (
    <Tooltip title={label} trigger={['hover', 'focus']}>
      <Button {...props} className={`stock-compact-action ${props.className ?? ''}`} shape="circle" icon={icon} aria-label={label} />
    </Tooltip>
  );
  const showSecondaryColumns = screens.xl === true;
  const columns = [
    {
      title: '', key: 'thumbnail', width: 60,
      render: (_: unknown, record: StockItem) => <img className="stock-compact-thumb" src={getStockThumbnail(record)} alt={record.name} loading="lazy" onError={event=>{event.currentTarget.onerror=null;event.currentTarget.src=DEFAULT_STOCK_THUMBNAIL;}} />
    },
    {
      title: t('stock.item.name'),
      dataIndex: 'name',
      render: (text: string) => compactText(text, text)
    },
    {
      title: t('stock.item.sku'),
      dataIndex: 'sku',
      width: 120,
      render: (text?: string) => compactText(text || '—', text || '—')
    },
    {
      title: t('stock.item.category'),
      dataIndex: 'category',
      width: 120,
      render: (text: string, record: StockItem) => { const category=categories.find(item=>item.id===text); const label=record.categoryPath || category?.name?.[locale] || category?.name?.['en-US'] || '—'; return compactText(label, label); }
    },
    {
      title: (
        <Tooltip title={t('stock.table.price_jpy')} trigger={['hover', 'focus']}>
          <span className="stock-compact-price-heading" tabIndex={0} aria-label={t('stock.table.price_jpy')}>
            {t('stock.table.price_short')}
          </span>
        </Tooltip>
      ),
      key: 'price',
      width: 100,
      hidden: !showSecondaryColumns,
      render: (_: unknown, record: StockItem) => record.actualSale
        ? compactText(`${record.actualSale.currency} ¥${record.actualSale.amount.toLocaleString(locale)}`, `${record.actualSale.currency} ¥${record.actualSale.amount.toLocaleString(locale)}`)
        : compactText(t('sale.pending'), t('sale.pending'))
    },
    {
      title: t('stock.item.quantity'),
      dataIndex: 'stock',
      width: 72,
      hidden: !showSecondaryColumns,
      render: (val: number | null | undefined) => compactText((val ?? 0).toLocaleString(locale), (val ?? 0).toLocaleString(locale))
    },
    {
      title: t('stock.table.status'),
      key: 'status',
      width: 88,
      hidden: !showSecondaryColumns,
      render: (_: any, record: StockItem) =>
        record.isNew ? <Tag color="orange">{t('stock.status.new')}</Tag> : <Tag color="blue">{t('stock.status.modified')}</Tag>
    },
    {
      title: t('cart.availability_label'),
      key: 'cartEnabled',
      width: 124,
      render: (_: unknown, record: StockItem) => renderCartSwitch(record)
    },
    {
      title: t('stock.table.action'),
      key: 'action',
      width: 184,
      fixed: 'right' as const,
      render: (_: any, record: StockItem) => (
        <Space className="stock-compact-actions" size={4}>
          {actionButton(t('master.title')+' '+record.name, <DatabaseOutlined aria-hidden/>, {disabled:record.isNew,onClick:()=>setCatalogId(record.key)})}
          {actionButton(t('pricing.title')+' '+record.name, <DollarOutlined aria-hidden/>, {disabled:record.isNew,onClick:()=>setPricingId(record.key)})}
          {actionButton(t('marker.assigned')+' '+record.name, <TagsOutlined aria-hidden/>, {disabled:record.isNew,onClick:()=>openMarkers(record.key)})}
          {actionButton(t('stock.master.edit_detail')+' '+record.name, <EditOutlined aria-hidden/>, {onClick:()=>record.catalogDriven?setCatalogId(record.key):void openExistingDrawer(record)})}
          {actionButton(t('catalog.delete')+' '+record.name, <DeleteOutlined aria-hidden/>, {danger:true,onClick:()=>confirmDelete(record)})}
        </Space>
      )
    }
  ];

  const renderMobileCards = () => (
    <div className="stock-mobile-grid">
      {filteredData.map((item) => {
        const image = getStockThumbnail(item);
        const localizedTitle = getLocalizedFallback(item.nameL10n, item.name);
        return (
          <Card key={item.key} className="stock-mobile-card app-shadow-low">
            <div className="stock-mobile-card-body">
              <img src={image} alt={localizedTitle} className="stock-mobile-thumb" loading="lazy" onError={event=>{event.currentTarget.onerror=null;event.currentTarget.src=DEFAULT_STOCK_THUMBNAIL;}} />
              <div className="stock-mobile-main">
                <Text strong className="stock-mobile-title" title={localizedTitle}>
                  {localizedTitle}
                </Text>
                  <Space size={8} wrap>
                    <Tag color={item.isNew ? 'orange' : 'blue'}>{item.isNew ? t('stock.status.new') : t('stock.status.modified')}</Tag>
                    {item.sku ? <Text type="secondary">{t('stock.item.sku')}: {item.sku}</Text> : null}
                    {item.dynamicAttributes?.netContent ? <Tag>{`${t('stock.item.net_content')}: ${item.dynamicAttributes.netContent}`}</Tag> : null}
                    {item.dynamicAttributes?.packSize ? <Tag>{`${t('stock.item.pack_size')}: ${item.dynamicAttributes.packSize}`}</Tag> : null}
                  </Space>
              </div>
              <div className="stock-mobile-side">
                <div className="stock-mobile-metric stock-mobile-price">
                  {item.actualSale?<CardPrice amount={item.actualSale.amount} currency={item.actualSale.currency}/>:<Text>{t('sale.pending')}</Text>}
                </div>
                <Text className="stock-mobile-metric">
                  <DatabaseOutlined /> {item.stock}
                </Text>
                {renderCartSwitch(item, localizedTitle)}
                <Space className="stock-compact-actions" size={6}>
                  {actionButton(t('master.title')+' '+localizedTitle, <DatabaseOutlined aria-hidden/>, {disabled:item.isNew,onClick:()=>setCatalogId(item.key)})}
                  {actionButton(t('pricing.title')+' '+localizedTitle, <DollarOutlined aria-hidden/>, {disabled:item.isNew,onClick:()=>setPricingId(item.key)})}
                  {actionButton(t('marker.assigned')+' '+localizedTitle, <TagsOutlined aria-hidden/>, {disabled:item.isNew,onClick:()=>openMarkers(item.key)})}
                  {actionButton(t('stock.master.edit_detail')+' '+localizedTitle, <EditOutlined aria-hidden/>, {onClick:()=>item.catalogDriven?setCatalogId(item.key):void openExistingDrawer(item)})}
                  {actionButton(t('catalog.delete')+' '+localizedTitle, <DeleteOutlined aria-hidden/>, {danger:true,onClick:()=>confirmDelete(item)})}
                </Space>
              </div>
            </div>
          </Card>
        );
      })}
      {filteredData.length === 0 ? (
        <Card className="stock-mobile-card app-shadow-low">
          <Space direction="vertical" align="center" style={{ width: '100%', padding: '1.5rem 0' }}>
            <InboxOutlined style={{ fontSize: '1.75rem', color: '#d9d9d9' }} />
            <Text type="secondary">{t('stock.empty')}</Text>
          </Space>
        </Card>
      ) : null}
    </div>
  );

  return (
    <div className={embedded?'product-records-workspace':undefined} style={{ padding: isMobile ? `0 0 ${MOBILE_BOTTOM_PADDING} 0` : `0 0 ${DESKTOP_BOTTOM_PADDING} 0` }}>
      {!embedded&&<Breadcrumb style={{ marginBottom: '1rem' }} items={[{ title: t('nav.dashboard') }, { title: t('products.title') }]} />}
      <Drawer className="marker-drawer" title={t('marker.assigned')} width="min(100vw,620px)" open={!!markerId} onClose={closeMarkers} maskClosable={false} destroyOnClose>{markerId&&<ProductMarkerEditor productId={markerId} onDirtyChange={setMarkerDirty} onBusyChange={setMarkerBusy}/>}</Drawer>


      {embedded?<div className="record-intake-actions">
        <div className="intake-methods">
          <Button data-testid="ai-quick-snap-button" type="primary" icon={<CameraOutlined />} onClick={() => setIsQuickAddVisible(true)}>{t('photo.intake_action')}</Button>
          <div ref={setNumberEntryTarget}/>
        </div>
        <Input aria-label={t('stock.master.search_placeholder')} placeholder={t('stock.master.search_placeholder')} prefix={<SearchOutlined />} value={searchText} onChange={e=>searchChanged(e.target.value)}/>
        <Button icon={<PlusOutlined />} onClick={handleAddRow} data-testid="stock-master-add-row">{t('stock.master.add_row')}</Button>
      </div>:<div className={`stock-toolbar ${isMobile ? 'stock-toolbar-mobile' : ''} ${toolbarCompact ? 'stock-toolbar-compact' : ''}`}>
        <div style={{ minWidth: 0 }}>
          <Title level={3} style={{ margin: 0 }} className="stock-page-title" data-testid="stock-master-title">
            {t(embedded?'products.collection':'stock.master.title')}{embedded&&<span className="record-count">{total}</span>}
          </Title>
          <Text type="secondary">{t(embedded?'products.collection_hint':'stock.master.subtitle')}</Text>
        </div>

        {isMobile ? (
          <Space direction="vertical" style={{ width: '100%' }} size={8}>
            <Input
              placeholder={t('stock.master.search_placeholder')}
              prefix={<SearchOutlined />}
              value={searchText}
              onChange={(e) => searchChanged(e.target.value)}
            />
            <div className="stock-mobile-product-actions">
                <Button type="default" icon={<PlusOutlined />} onClick={handleAddRow} block data-testid="stock-master-add-row">
                  {t('stock.master.add_row')}
                </Button>
                <Button data-testid="ai-quick-snap-button" type="primary" icon={<CameraOutlined />} onClick={() => setIsQuickAddVisible(true)} block>
                  {t('photo.title')}
                </Button>
                <div ref={setNumberEntryTarget}/>
            </div>
          </Space>
        ) : (
          <Space direction={embedded?'horizontal':'vertical'} align={embedded?'center':'end'} size={12} wrap={embedded}>
            <Input
              placeholder={t('stock.master.search_placeholder')}
              prefix={<SearchOutlined />}
              style={{ width: 'min(20rem, 100%)' }}
              value={searchText}
              onChange={(e) => searchChanged(e.target.value)}
            />
              <Space wrap>
                <Text type="secondary" style={{ marginRight: 12 }}>
                  {syncStatus === 'saving' ? t('stock.drawer.sync.saving') : 
                   syncStatus === 'saved' ? t('stock.drawer.sync.saved') : ''}
                </Text>
                <Button type="default" icon={<PlusOutlined />} onClick={handleAddRow} data-testid="stock-master-add-row">
                  {t('stock.master.add_row')}
                </Button>
                <Button data-testid="ai-quick-snap-button" type="primary" icon={<CameraOutlined />} onClick={() => setIsQuickAddVisible(true)}>
                  {t('photo.title')}
                </Button>
                <div ref={setNumberEntryTarget}/>
              </Space>
          </Space>
        )}
      </div>}

      <div className="record-utilities">
        <div ref={setPhotoQueueTarget}/>
        <ProductCatalogPanel currencies={currencies} id={catalogId} onChoose={setCatalogId} entries={dataSource.filter(row=>!row.isNew)} quickPublishMerchantSubject={quickPublishMerchantSubject}
          searchEntries={pickArchiveProduct} getExportIds={api.merchantArchiveExport} onSaved={refreshArchive}/>
      </div>
      <div className="record-view-bar product-cart-toolbar">
        {embedded&&<Segmented aria-label={t('products.view')} value={recordView} onChange={value=>setRecordView(value as 'gallery'|'manage')} options={[{label:t('products.gallery'),value:'gallery'},{label:t('products.manage'),value:'manage'}]}/>}
        {embedded&&<span>{t('products.original_images')}</span>}
        <ProductCartBulkAction
          allEnabled={allCartEnabled}
          onPreview={count => setAllCartEnabled(count === 0)}
          onChange={(ids, enabled) => {
            updateCartAvailability(ids, enabled);
            setAllCartEnabled(true);
          }} />
      </div>

      <ProductPricingPanel id={pricingId} onClose={()=>setPricingId(undefined)} onSaved={sheet=>setDataSource(prior=>prior.map(row=>row.key===sheet.productId?{...row,actualSale:sheet.regular??undefined}:row))}/>
      {listFailed&&<Alert type="error" message={t('products.archive_failed')} action={<Button onClick={refreshArchive}>{t('catalog.retry')}</Button>}/>}
      {listBusy&&<div role="status" className="record-page-status"><Spin aria-label={t('products.archive_loading')}/></div>}
      {!listBusy&&!listFailed&&(embedded&&recordView==='gallery'?<div className="product-record-grid">{filteredData.map(item=>{
        const image=item.mediaGallery?.find(media=>media.type==='image')?.url;
        const name=getLocalizedFallback(item.nameL10n,item.name);
        const category=categories.find(c=>c.id===item.category);
        return <article className="product-record-pin" key={item.key}>
          <button className="record-cover" onClick={()=>setCatalogId(item.key)} aria-label={t('store.detail_label',{name})}>
            {image?<img src={image} alt={name} loading="lazy" onError={event=>{event.currentTarget.onerror=null;event.currentTarget.src=DEFAULT_STOCK_THUMBNAIL;}}/>:<span className="record-no-image"><InboxOutlined/>{t('gallery.pending')}</span>}
            {!!item.mediaCount&&<span className="record-image-count"><PictureOutlined/> {item.mediaCount}</span>}
          </button>
          <div className="record-caption"><div className="record-meta"><span>{t('stock.item.sku')} · {item.sku||t('rec.not_stated')}</span><span>{t(item.isNew?'stock.status.new':'stock.status.modified')}</span></div>
            <button className="record-title" onClick={()=>setCatalogId(item.key)}><h3>{name}</h3></button>
            <ProductBrand brand={item.brand}/><p>{item.categoryPath||(category?getLocalizedFallback(category.name):t('master.title'))}</p>{item.specification&&<p className="record-specification">{item.specification}</p>}
            <ProductStars value={item.rating} productId={item.isNew||item.visibilityStatus==='DRAFTER_ONLY'?undefined:item.key}/><div className="record-sale-state">{item.actualSale?<CardPrice amount={item.actualSale.amount} currency={item.actualSale.currency}/>:t('sale.pending')}</div>
            {renderCartSwitch(item, name)}
            <div className="record-card-actions marker-product-actions"><Tooltip title={t('marker.assigned')}><Button className="marker-product-trigger" icon={<TagsOutlined aria-hidden/>} aria-label={t('marker.assigned')+' '+name} disabled={item.isNew} onClick={()=>openMarkers(item.key)}/></Tooltip><Button aria-label={t('master.title')+' '+name} onClick={()=>setCatalogId(item.key)}>{t('catalog.detailsShort')}</Button><Button type="text" aria-label={t('pricing.title')+' '+name} onClick={()=>setPricingId(item.key)}>{t('catalog.priceShort')}</Button><Button type="text" danger icon={<DeleteOutlined/>} aria-label={t('catalog.delete')+' '+name} onClick={()=>confirmDelete(item)}/></div>
          </div>
        </article>;
      })}{filteredData.length===0&&<div className="record-empty"><InboxOutlined/><p>{t('stock.empty')}</p></div>}</div>:isMobile ? (
        renderMobileCards()
      ) : (
        <Card styles={{ body: { padding: 0 } }} style={{ overflow: 'hidden', borderRadius: '0.75rem' }} className="app-shadow-medium">
          <Table
            dataSource={filteredData}
            columns={columns}
            className="stock-compact-table"
            tableLayout="fixed"
            pagination={false}
            locale={{
              emptyText: (
                <div style={{ padding: '2.5rem' }}>
                  <InboxOutlined style={{ fontSize: '2rem', color: '#d9d9d9' }} />
                  <p>{t('stock.empty')}</p>
                </div>
              )
            }}
          />
        </Card>
      ))}
      {total>merchantArchivePageSize&&<div className="record-page-nav" role="group" aria-label={t('products.archive_navigation')}>
        <Button disabled={page===0||listBusy||listFailed} onClick={()=>changePage(page-1)}>{t('rec.previous')}</Button>
        <span aria-live="polite">{page+1} / {Math.ceil(total/merchantArchivePageSize)}</span>
        <Button disabled={(page+1)*merchantArchivePageSize>=total||listBusy||listFailed} onClick={()=>changePage(page+1)}>{t('rec.next')}</Button>
      </div>}

      <Drawer
        rootClassName={'stock-drawer'+(editingItem?.isNew?' manual-product-create':'')}
        title={
          <Space direction="vertical" size={0}>
            <span>{t(editingItem?.createRequestId&&editingItem.isNew?'stock.master.add_row':'stock.drawer.title')}</span>
            {isMobile && (
              <Text type="secondary" style={{ fontSize: 12 }}>
                {syncStatus === 'saving'
                  ? t('stock.drawer.sync.saving')
                  : syncStatus === 'saved'
                  ? t('stock.drawer.sync.saved')
                  : t('stock.drawer.sync.ready')}
              </Text>
            )}
          </Space>
        }
        width={isMobile ? undefined : 400}
        height={isMobile ? MOBILE_DRAWER_HEIGHT : undefined}
        placement={isMobile ? 'bottom' : 'right'}
        onClose={closeDrawer}
        open={isDrawerVisible}
        destroyOnClose={true}
        extra={
          isMobile && !editingItem?.isNew ? null : (
            <Space>
               <Button onClick={closeDrawer}>{t('common.cancel')}</Button>
              <Button onClick={handleDrawerSave} type="primary" loading={syncStatus === 'saving'}>
                {t('stock.drawer.save')}
              </Button>
            </Space>
          )
        }
      >
        <Form form={form} layout="vertical" onValuesChange={handleDrawerValuesChange}>
          {isMobile && !editingItem?.isNew && (
            <Text type="secondary" style={{ display: 'block', marginBottom: 12 }}>
              {t('stock.drawer.autosave_hint')}
            </Text>
          )}
          {editingItem?.isNew&&<p role="status">{t('product.create.help')}</p>}
          <Tabs
            activeKey={activeTabKey}
            onChange={setActiveTabKey}
            items={[
              {
                key: 'basic',
                label: t('stock.tabs.basic'),
                children: (
                  <>
                    <Form.Item name="nameL10n" label={`${t('stock.item.name')}`} rules={[{validator:(_,value)=>!editingItem?.isNew||value?.['ja-JP']?.trim()?Promise.resolve():Promise.reject(new Error(t('master.japanese_required')))}]}>
                      <L10nInput displayLanguages
                         locales={['zh-CN', 'ja-JP', 'en-US']}
                        requestTranslation={editingItem?.isNew?undefined:requestTranslationSuggestion}
                        placeholder={t('stock.l10n.name_placeholder')}
                        loadingSuggestionText={t('stock.l10n.ai_loading')}
                        suggestionPrefixText={t('stock.l10n.ai_prefix')}
                        applySuggestionText={t('stock.l10n.ai_apply')}
                      />
                    </Form.Item>
                    {basisEnabled&&(!editingItem?.isNew||editingItem.createRequestId)&&
                      <Form.Item name="merchantBasis"><ProductBasisFields currencies={currencies} saleUnit={editingItem?.actualSale?.unit}/></Form.Item>}
                    <Form.Item name="sku" label={t('stock.item.sku')}>
                       <Input placeholder={t('stock.item.sku_placeholder')} />
                    </Form.Item>
                    <Form.Item name="brand" label={t('stock.item.brand')}>
                       <Input placeholder={t('stock.item.brand_placeholder')} />
                    </Form.Item>
                    <Form.Item noStyle shouldUpdate={(before,after)=>before.categoryNodeId!==after.categoryNodeId||before.categoryNodeIds!==after.categoryNodeIds}>
                      {({getFieldValue,setFieldsValue})=><Form.Item label={t('stock.item.category')}>
                        <CategoryTreeMultiPicker nodes={createTree} values={getFieldValue('categoryNodeIds')??[]} primary={getFieldValue('categoryNodeId')??null}
                          onChange={(categoryNodeIds,categoryNodeId)=>setFieldsValue({categoryNodeIds,categoryNodeId})}/>
                      </Form.Item>}
                    </Form.Item>
                    {!editingItem?.isNew&&<Form.Item name="category" label={t('stock.item.category')}
                      getValueProps={value=>{
                        const category=categories.find(row=>row.id===value);
                        const label=category ? getLocalizedFallback(category.name) :
                          value===editingItem?.category ? editingItem?.categoryPath : value;
                        return {value:label??''};
                      }}>
                      <Input placeholder={t('stock.item.category_input_placeholder')}/>
                    </Form.Item>}
                    {editingItem?.isNew?<>
                      <Form.Item name="specificationL10n" label={t('master.specifications')}>
                        <L10nInput displayLanguages locales={['zh-CN','ja-JP','en-US']}/>
                      </Form.Item>
                    </>:null}
                    {activeCategoryAttributes.length > 0 && (
                      <Text strong style={{ display: 'block', marginBottom: 8 }}>
                        {t('stock.dynamic.section')}
                      </Text>
                    )}
                    {activeCategoryAttributes.length > 0 ? (
                      <Row gutter={[MOBILE_DYNAMIC_GUTTER, isMobile ? MOBILE_DYNAMIC_GUTTER : DESKTOP_DYNAMIC_GUTTER]}>
                        {activeCategoryAttributes.map((field) => (
                          <Col key={field.key} xs={24} sm={24} md={12} lg={12}>
                            <Form.Item name={['dynamicAttributes', field.key]} label={getFieldLabel(field, t)}>
                              {field.type === 'number' ? (
                                <InputNumber style={{ width: '100%' }} />
                              ) : field.type === 'select' ? (
                                <Select options={field.options?.map((option) => ({ value: option, label: option }))} />
                              ) : (
                                <Input />
                              )}
                            </Form.Item>
                          </Col>
                        ))}
                      </Row>
                    ) : null}
                    <Text strong style={{ display: 'block', marginBottom: 8 }}>
                      {t('stock.dynamic.ai_section')}
                    </Text>
                    <Row gutter={[MOBILE_DYNAMIC_GUTTER, isMobile ? MOBILE_DYNAMIC_GUTTER : DESKTOP_DYNAMIC_GUTTER]}>
                      <Col key="netContent" xs={24} sm={24} md={12} lg={12}>
                        <Form.Item name={['dynamicAttributes', 'netContent']} label={t('stock.item.net_content')}>
                          <Input placeholder={t('stock.item.net_content_placeholder')} />
                        </Form.Item>
                      </Col>
                      <Col key="pricePerUnit" xs={24} sm={24} md={12} lg={12}>
                        <Form.Item name={['dynamicAttributes', 'pricePerUnit']} label={t('stock.item.price_per_unit')}>
                          <Input placeholder={t('stock.item.price_per_unit_placeholder')} />
                        </Form.Item>
                      </Col>
                      <Col key="packSize" xs={24} sm={24} md={12} lg={12}>
                        <Form.Item name={['dynamicAttributes', 'packSize']} label={t('stock.item.pack_size')}>
                          <Input placeholder={t('stock.item.pack_size_placeholder')} />
                        </Form.Item>
                      </Col>
                      <Col key="storageHint" xs={24} sm={24} md={12} lg={12}>
                        <Form.Item name={['dynamicAttributes', 'storageHint']} label={t('stock.item.storage_hint')}>
                          <Input placeholder={t('stock.item.storage_hint_placeholder')} />
                        </Form.Item>
                      </Col>
                    </Row>
                    <Form.Item name="storageCondition" label={t('stock.item.storage_condition')}>
                      <Radio.Group
                        optionType="button"
                        options={[
                          { value: 'AMBIENT', label: t('stock.storage.ambient') },
                          { value: 'CHILLED', label: t('stock.storage.chilled') }
                        ]}
                      />
                    </Form.Item>
                    <Form.Item name="orderMethod" label={t('stock.item.order_method')}>
                      <Radio.Group
                        optionType="button"
                        options={[
                          { value: 'PRE_ORDER', label: t('stock.order.pre_order') },
                          { value: 'DIRECT_BUY', label: t('stock.order.direct_buy') }
                        ]}
                      />
                    </Form.Item>
                    {!editingItem?.isNew&&<Form.Item label={t('stock.item.price')}>
                      <Space direction="vertical" style={{width:'100%'}}>
                        <Text>{editingItem?.actualSale?<CardPrice amount={editingItem.actualSale.amount} currency={editingItem.actualSale.currency}/>:t('sale.pending')}</Text>
                        <Button onClick={()=>{closeDrawer();setPricingId(editingItem?.key);}}>{t('pricing.open_regular')}</Button>
                      </Space>
                    </Form.Item>}
                    {!editingItem?.isNew&&<Form.Item name="stock" label={t('stock.item.quantity')}>
                      <InputNumber style={{ width: '100%' }} />
                    </Form.Item>}
                    <Form.Item name="descriptionL10n" label={`${t('stock.item.description')}`}>
                      <L10nInput displayLanguages
                         locales={['zh-CN', 'ja-JP', 'en-US']}
                        requestTranslation={editingItem?.isNew?undefined:requestTranslationSuggestion}
                        placeholder={t('stock.l10n.description_placeholder')}
                        loadingSuggestionText={t('stock.l10n.ai_loading')}
                        suggestionPrefixText={t('stock.l10n.ai_prefix')}
                        applySuggestionText={t('stock.l10n.ai_apply')}
                      />
                    </Form.Item>
                    <Form.Item name="mediaGallery" label={t('stock.media.label')}>
                      <MediaGallery
                         locales={['zh-CN', 'ja-JP', 'en-US']}
                        requestTranslation={editingItem?.isNew?undefined:requestTranslationSuggestion}
                        emptyDescriptionText={t('stock.media.empty')}
                        mediaTitlePrefixText={t('stock.media.item_prefix')}
                        addMediaText={t('stock.media.add')}
                        urlPlaceholderText={t('stock.media.url_placeholder')}
                        imageLabelText={t('stock.media.image')}
                        videoLabelText={t('stock.media.video')}
                        titlePlaceholderText={t('stock.media.title_placeholder')}
                      />
                    </Form.Item>
                  </>
                )
              },
              {
                key: 'priceTiers',
                label: t('stock.tabs.price_tiers'),
                children: (
                  <Form.List name="priceTiers">
                    {(fields, { add, remove }) => (
                      <Space direction="vertical" style={{ width: '100%' }}>
                        {fields.map((field) => (
                          <Card key={field.key} size="small" className="price-tier-card">
                            <Row gutter={8} align="middle">
                              <Col span={10}>
                                <Form.Item
                                  name={[field.name, 'tierName']}
                                  label={t('stock.price_tier.tier_name')}
                                  style={{ marginBottom: 8 }}
                                >
                                  <Input placeholder={t('stock.price_tier.tier_placeholder')} />
                                </Form.Item>
                              </Col>
                              <Col span={10}>
                                <Form.Item
                                  name={[field.name, 'price']}
                                  label={t('stock.price_tier.price')}
                                  style={{ marginBottom: 8 }}
                                >
                                  <InputNumber style={{ width: '100%' }} />
                                </Form.Item>
                              </Col>
                              <Col span={4} style={{ textAlign: 'right', paddingBottom: 8 }}>
                                <Button onClick={() => remove(field.name)} danger size="small" icon={<DeleteOutlined />} />
                              </Col>
                            </Row>
                            <Form.Item
                              name={[field.name, 'agentOnly']}
                              valuePropName="checked"
                              style={{ marginBottom: 0 }}
                            >
                              <Checkbox>{t('stock.price_tier.agent_only')}</Checkbox>
                            </Form.Item>
                          </Card>
                        ))}
                        <Button onClick={() => add()} type="dashed" block icon={<PlusOutlined />}>
                          {t('stock.price_tier.add')}
                        </Button>
                      </Space>
                    )}
                  </Form.List>
                )
              },
              {
                key: 'merchantCodes',
                label: t('stock.tabs.merchant_codes'),
                children: (
                  <Form.List name="merchantSkuEntries">
                    {(fields, { add, remove }) => (
                      <Space direction="vertical" style={{ width: '100%' }}>
                        {fields.map((field) => (
                          <Row key={field.key} gutter={8} align="middle">
                            <Col span={10}>
                              <Form.Item
                                name={[field.name, 'merchant']}
                                label={t('stock.merchant_codes.merchant')}
                                style={{ marginBottom: 8 }}
                              >
                                <Select
                                  placeholder={t('stock.merchant_codes.merchant_placeholder')}
                                  labelRender={({label})=>label??t('rec.not_stated')}
                                  options={suppliers.map(s => ({
                                    value: s.id,
                                    label: getLocalizedFallback(s.name, '—')
                                  }))}
                                />
                              </Form.Item>
                            </Col>
                            <Col span={10}>
                              <Form.Item
                                name={[field.name, 'sku']}
                                label={t('stock.merchant_codes.sku')}
                                style={{ marginBottom: 8 }}
                              >
                                <Input placeholder={t('stock.merchant_codes.sku_placeholder')} />
                              </Form.Item>
                            </Col>
                            <Col span={4} style={{ display: 'flex', alignItems: 'flex-end', paddingBottom: 8 }}>
                              <Button onClick={() => remove(field.name)} danger icon={<DeleteOutlined />} />
                            </Col>
                          </Row>
                        ))}
                        <Button onClick={() => add()} type="dashed" block>
                          {t('stock.merchant_codes.add')}
                        </Button>
                      </Space>
                    )}
                  </Form.List>
                )
              }
            ]}
          />
        </Form>
      </Drawer>
        {!embedded&&<div className="stock-mobile-fab-group">
          <Button
            shape="circle"
            icon={<PlusOutlined />}
            aria-label={t('stock.master.add_row')}
            size="large"
            className="app-shadow-medium"
            onClick={handleAddRow}
          />
        </div>}
      <CostcoOnboardingPanel numberEntryTarget={numberEntryTarget} suppliers={suppliers} photoOpen={isQuickAddVisible} photoQueueTarget={photoQueueTarget} onPhotoClose={()=>setIsQuickAddVisible(false)} onOpenProduct={setCatalogId} onConfirmed={refreshArchive}/>
    </div>
  );
}
