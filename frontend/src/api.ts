import {maintenanceEvent, saveOperation} from './merchantOperation';
import {applyRegionHeaders} from './storefrontRegion';
import { message } from 'antd';
import { retryRead, ReadRequestError, isTransientReadStatus } from './readRecovery';
import { prepareCatalogImageUpload, prepareImageUpload } from './imageUpload';
import type {RecommendationIssueDateReview,RecommendationIssueDateRequest,RecommendationIssueDateSource} from './components/RecommendationIssueDateEditor';
export type {RecommendationIssueDateReview,RecommendationIssueDateRequest} from './components/RecommendationIssueDateEditor';
import {
    clearAuthSession,
    getStoredAccessToken,
    getStoredCsrfToken,
    getTestInjectedRole,
    getTestInjectedUser,
    storeAuthSession,
    type AuthenticatedUser
} from './authStorage';

export type ProductTrashRow={id:string;name:Record<string,string>;itemNumber:string|null;merchantId:number;deletedAt:string|null;deletedBy:number|null;version:number;imageCount:number;recommendationIds:number[]};
export const productTrashApi={
 list:(deleted=true)=>storeGet<ProductTrashRow[]>(`/api/admin/products/trash?deleted=${deleted}`),
 remove:(rows:{id:string;version:number}[])=>postJson<boolean,typeof rows>('/api/admin/products/trash/delete',rows),
 restore:(row:{id:string;version:number})=>postJson<boolean,typeof row>('/api/admin/products/trash/restore',row)
};
import { getStoredLocale, translate } from './i18n';
import { accountGateMessage } from './accountAvailability';

export type Metrics = {
    users: number;
    trips: number;
    orders: number;
    gmV: number;
    orderStatusCounts?: Record<string, number>;
    latencyP95Ms?: Record<string, number>;
    latencyP99Ms?: Record<string, number>;
    slowEndpoints?: string[];
};

export type MailSettingsView = { version:number; enabled:boolean; host:string; port:number; tlsMode:'STARTTLS'|'TLS'; username:string;
 fromAddress:string; replyTo:string; passwordStored:boolean; keyId:string|null; keyReady:boolean; updatedAt:string|null;
 allowedHosts:string[]; testRecipients:string[] };
export type MailSettingsEdit = Pick<MailSettingsView,'version'|'enabled'|'host'|'port'|'tlsMode'|'username'|'fromAddress'|'replyTo'> & {password?:string};
export type AiSettingsView = {revision:number;endpoint:string;model:string;apiKeyStored:boolean;secretKeyReady:boolean;deploymentCredentialAvailable:boolean;updatedAt:string|null};
export type AiModels = {endpoint:string;models:string[]};

export type Trip = {
    id: number;
    agentId: number;
    deliveryArea: string;
    deliveryDate: string;
    executionDate: string;
    status: string;
    statusUpdatedAt?: string;
    settlementFrozen?: boolean;
    settlementFreezeStage?: string;
    settlementFreezeReason?: string;
};

export type OrderLine = {
    brand?:string|null;itemNumber?:string|null;model?:string|null;packaging?:string|null;saleUnit?:string|null;specifications?:Record<string,string>;
    id?: number;
    skuId: string;
    itemName: string;
    names?:Record<string,string>;currency?:string;priceRevision?:number;
    spec?: string;
    quantity: number;
    purchasedQuantity?: number;
    unitPrice: number;
    pickingConfirmed?: boolean;
};

export type Order = {
    held?: boolean;
    bound?: boolean;
    orderRevision?: number;
    deliverySnapshot?: {version:number;contactName:string;countryRegion:string;city:string;addressLine:string;phone?:string|null;postalCode?:string|null}|null;
    currency?:string;
    id: number;
    businessId: string;
    customerId: number | null;
    merchantCustomerAlias?: string | null;
    tripId?: number | null;
    desiredDeliveryWindow?: string;
    status: string;
    statusUpdatedAt?: string;
    paymentMethod?: string;
    paymentStatus?: string;
    deliveryStatus?: string;
    totalAmount: number;
    receiptConfirmedAt?: string;
    receiptConfirmedBy?: string;
    billingConfirmedAt?: string;
    billingConfirmedBy?: string;
    lines: OrderLine[];
};

export type SupportConversation={id:number;buyerId:number;status:string;lastMessageAt:string;buyerUnread:number;supportUnread:number;buyerReadMessageId:number|null;supportReadMessageId:number|null};
export type SupportOrderCard={id:number;businessId:string;status:string;totalAmount:string;currency:string};
export type SupportMessage={id:number;conversationId:number;senderType:'BUYER'|'SUPPORT';senderId:number|null;text:string;order:SupportOrderCard|null;createdAt:string};
export type SupportThread={conversation:SupportConversation;messages:SupportMessage[];hasMore:boolean;cursor:number};
export type MemoryFact={id:string;fact:string;createdAt?:string;updatedAt?:string};
type MemoryFactWire=Omit<MemoryFact,'fact'>&{fact?:string;memory?:string};
const memoryFacts=async(request:Promise<MemoryFactWire[]>):Promise<MemoryFact[]> => (await request).map(value=>({id:value.id,fact:value.fact??value.memory??'',createdAt:value.createdAt,updatedAt:value.updatedAt}));
async function apiRequest<T>(url:string,method='GET',body?:unknown):Promise<T>{
    const response=await authorizedFetch(url,{method,body:body===undefined?undefined:JSON.stringify(body)},{withJsonContentType:body!==undefined,includeCsrfToken:method!=='GET'});
    if(!response.ok)throw new Error(await parseErrorMessage(response));
    return parseSuccessPayload<T>(response);
}
export const supportApi={
    mine:()=>apiRequest<SupportConversation>('/api/support/me'),
    inbox:(search='')=>apiRequest<SupportConversation[]>('/api/support/conversations?'+new URLSearchParams({search})),
    thread:(id:number,afterId=0)=>apiRequest<SupportThread>(`/api/support/conversations/${id}?afterId=${afterId}`),
    send:(id:number,text:string,orderId?:number)=>apiRequest<SupportMessage>(`/api/support/conversations/${id}/messages`,'POST',{text,orderId}),
    read:(id:number,throughId:number)=>apiRequest<SupportConversation>(`/api/support/conversations/${id}/read`,'POST',{throughId}),
    memories:(id:number,query='')=>memoryFacts(apiRequest<MemoryFactWire[]>(`/api/support/conversations/${id}/memories?`+new URLSearchParams({query})))
};
export const memoryApi={
    mine:()=>memoryFacts(apiRequest<MemoryFactWire[]>('/api/memories/me')),
    clear:(confirmation:string)=>apiRequest<{state:string}>('/api/memories/me','DELETE',{confirmation}),
    deleteAccount:(confirmation:string)=>apiRequest<{state:string}>('/api/memories/me/account','DELETE',{confirmation}),
    deletionStatus:()=>apiRequest<{state:string;accountDeleteRequested?:boolean}>('/api/memories/me/deletion-status'),
    adminList:(buyerId:number)=>memoryFacts(apiRequest<MemoryFactWire[]>(`/api/memories/admin/buyers/${buyerId}`)),
    adminClear:(buyerId:number,confirmation:string)=>apiRequest<{state:string}>(`/api/memories/admin/buyers/${buyerId}`,'DELETE',{confirmation})
};

export type CustomerAmendmentLine = {productId:string;quantity:number;priceToken?:string|null;priceRevision?:number|null;currency?:string|null};
export type CustomerAmendmentDelivery = {contactName:string;phone?:string|null;countryRegion:string;city:string;addressLine:string;postalCode?:string|null};
export type CustomerAmendmentProduct = {id:string;name:Record<string,string>;amount:number;currency:string;unit:string;priceRevision:number;priceToken:string;brand?:string|null;itemNumber?:string|null;model?:string|null;packaging?:string|null;specifications?:Record<string,string>};
export type CustomerAmendmentSnapshot = Omit<CustomerAmendmentProduct,'amount'|'currency'|'priceRevision'|'priceToken'>;
export type CustomerAmendmentView = {orderId:number;revision:string;reason:string;editable:boolean;lines:CustomerAmendmentLine[];delivery:CustomerAmendmentDelivery|null;merchantId:number;tripId:number;currency:string;totalAmount:number;products:CustomerAmendmentProduct[];originalProducts?:CustomerAmendmentSnapshot[]};
export type CustomerAmendmentInput = {requestId:string;expectedRevision:string;lines:CustomerAmendmentLine[];delivery?:CustomerAmendmentDelivery};

export type User = {
    id: number;
    name: string;
    roles: Array<'CUSTOMER' | 'AGENT'>;
    rating: number;
    phone?: string;
    email?: string;
    note?: string;
    defaultAddress?: {
        contactName?: string;
        phone?: string;
        countryRegion?: string;
        city?: string;
        addressLine?: string;
        postalCode?: string;
        latitude?: number;
        longitude?: number;
    };
    socialAccounts?: Array<{
        platform?: string;
        handle?: string;
        displayName?: string;
        verified?: boolean;
        note?: string;
    }>;
};

export type ManagedUser = {
    id: number;
    username: string;
    name: string;
    email: string;
    roles: Array<'CUSTOMER' | 'AGENT'>;
    enabled: boolean;
    platformAdmin: boolean;
    emailVerified: boolean;
};
export type UserEdit = Pick<ManagedUser, 'username' | 'name' | 'email' | 'roles' | 'enabled'> & { password?: string };

export type AiExtractedItem = {
    id: string;
    originalName: string;
    matchedName: string;
    quantity: number;
    note: string;
    price: number;
    confidence: number;
};

export type AiParseResponse = {
    items: AiExtractedItem[];
};

export type AiTranslateResponse = {
    translatedText: string;
};

export type CategoryAttributeTemplateField = {
    key: string;
    labelKey?: string;
    label?: string;
    type: 'text' | 'number' | 'select';
    options?: string[];
};

export type MobileCategory = {
    id: string;
    name: Record<string, string>;
    description?: Record<string, string>;
    attributeTemplate: CategoryAttributeTemplateField[];
};

export type MobileSupplier = {
    id: string;
    name: Record<string, string>;
    description?: Record<string, string>;
    contactInfo?: string;
    onboardingRules?: Record<string, any>;
};
export type CostcoOnboardingJobView = {
 id:string;state:'QUEUED'|'AI_INTAKE'|'EVIDENCE_FETCH'|'AI_REVIEW'|'COMMITTING'|'COMPLETED'|'NEEDS_INPUT'|'RETRY_WAIT'|'FAILED'|'CANCELLED';
 supplierId?:string;market?:string;photo?:boolean;revision:number;itemNumber?:string;productId?:string;productVersion?:number;failureCode?:string;stage?:string;
 candidate?:{unknownFields?:string[];itemNumber:string;brand?:string;name:string;model?:string;specification?:string;packaging?:string;translatedNames:Record<string,string>;referencePrices?:{kind:string;amount:number|string;currency:string;channel?:string;taxStatus?:string;quantityBasis?:string;validFrom?:string;validUntil?:string;timeZone?:string;conditions?:string;sourceUrl:string;sourceSha256:string}[]};
};

export type PhotoObservation={id:string;productId:string;supplierId:string;market:string;amount:number|string|null;currency:string|null;unit:string|null;conditions:string|null;inStock:boolean;priceChanged:boolean;observedAt:string;confirmedAt:string};
export type PhotoStorageCondition='AMBIENT'|'FRESH'|'CHILLED'|'FROZEN';
export type PhotoQueueRow=CostcoOnboardingJobView&{createdAt:string;reviewReady?:boolean};
type PhotoTranscription={tags:{rawText:string}[];packagingLabels?:{rawText:string}[];productFeatures:string[];uncertainties:string[]};
export type PhotoReview={jobId:string;revision:number;supplierId:string;market:string;itemNumber:string|null;status:string;candidate:CostcoOnboardingJobView['candidate'];archiveDetails?:{descriptionJa:string|null;categoryNodeId:string|null;storageCondition:PhotoStorageCondition|null};photoFacts?:{amount:number|string|null;currency:string|null;unit:string|null;conditions:string|null;priceKind:string;productVisible:boolean;transcription?:PhotoTranscription};matches:{id:string;version:number;name:Record<string,string>;specification:Record<string,string>;packaging:string|null;eligible:boolean}[];history:PhotoObservation[];saved:PhotoObservation|null;sources?:{canonicalUrl:string;sha256:string;mediaType:string}[];officialImageAvailable?:boolean};
export const photoIntakeApi={
 supplement:async(id:string,revision:number,file:File)=>{
  const body=new FormData();
  body.append('revision',String(revision));
  body.append('file',file);
  const response=await authorizedFetch('/api/product-photo-intake/'+encodeURIComponent(id)+'/supplement',{method:'POST',body});
  if(!response.ok)throw Error(await parseErrorMessage(response));
  return parseSuccessPayload<CostcoOnboardingJobView>(response);
 },
 retry:(id:string,revision:number)=>postJson<CostcoOnboardingJobView,object>('/api/product-photo-intake/'+encodeURIComponent(id)+'/retry?'+new URLSearchParams({revision:String(revision)}),{}),
 queue:()=>storeGet<PhotoQueueRow[]>('/api/product-photo-intake'),
 image:async(id:string)=>{const r=await authorizedFetch('/api/product-photo-intake/'+encodeURIComponent(id)+'/official-image');if(!r.ok)throw Error(await parseErrorMessage(r));return r.blob();},
 review:(id:string,itemNumber?:string)=>storeGet<PhotoReview>('/api/product-photo-intake/'+encodeURIComponent(id)+(itemNumber?'?'+new URLSearchParams({itemNumber}):'')),
 confirm:(id:string,input:object)=>postJson<PhotoObservation,object>('/api/product-photo-intake/'+encodeURIComponent(id)+'/confirm',input),
 history:(id:string)=>storeGet<PhotoObservation[]>('/api/product-photo-intake/products/'+encodeURIComponent(id)),
 photo:async(id:string)=>{const r=await authorizedFetch('/api/product-photo-intake/'+encodeURIComponent(id)+'/photo');if(!r.ok)throw Error(await parseErrorMessage(r));return r.blob();}
};

export type QuickPublishItem={id:string;requestKey:string;jobId:string;state:string;productId:string|null;issueCode:string|null;revision:number;imageState:string|null;candidateImageUrl:string|null;sourcePage:string|null;matchBasis:string|null};
export type QuickPublishBatch={id:string;supplierId:string;market:string;state:string;total:number;processing:number;published:number;needsInformation:number;failed:number;excluded:number;items:QuickPublishItem[]};
export const photoQuickPublishApi={
 list:()=>storeGet<QuickPublishBatch[]>('/api/photo-quick-publish'),
 create:(input:{requestKey:string;supplierId:string;market:string})=>postJson<QuickPublishBatch,typeof input>('/api/photo-quick-publish',input),
 get:(id:string)=>storeGet<QuickPublishBatch>('/api/photo-quick-publish/'+encodeURIComponent(id)),
 seal:(id:string)=>postJson<QuickPublishBatch,object>('/api/photo-quick-publish/'+encodeURIComponent(id)+'/seal',{}),
 add:async(id:string,requestKey:string,files:File[])=>{const body=new FormData();body.append('requestKey',requestKey);files.forEach(file=>body.append('files',file));const response=await authorizedFetch('/api/photo-quick-publish/'+encodeURIComponent(id)+'/items',{method:'POST',body});if(!response.ok)throw Error(await parseErrorMessage(response));return parseSuccessPayload<QuickPublishBatch>(response);},
 exclude:(batch:string,item:string,revision:number)=>postJson<QuickPublishBatch,object>(`/api/photo-quick-publish/${encodeURIComponent(batch)}/items/${encodeURIComponent(item)}/exclude?revision=${revision}`,{}),
 supplement:async(batch:string,item:string,revision:number,file:File)=>{const body=new FormData();body.append('revision',String(revision));body.append('file',file);const response=await authorizedFetch(`/api/photo-quick-publish/${encodeURIComponent(batch)}/items/${encodeURIComponent(item)}/supplement`,{method:'POST',body});if(!response.ok)throw Error(await parseErrorMessage(response));return parseSuccessPayload<QuickPublishBatch>(response);},
 retryImage:(batch:string,item:string,revision:number)=>postJson<QuickPublishBatch,object>(`/api/photo-quick-publish/${encodeURIComponent(batch)}/items/${encodeURIComponent(item)}/image-retry?revision=${revision}`,{})
};

export type ProductBasis={mode:'PIECE'|'PER_100G';unit:string;referenceCost:number|string|null;currency:string;revision:number};
export type MobileProductResponse = {
        merchantBasis?:ProductBasis|null;
        categoryPath?:string;
        currentRegular?:ProductSale|null;
        product: {
              recordVersion?: number;
              cartEnabled?: boolean;
              catalogData?: unknown;
            id: string;
            name: Record<string, string>;
        description?: Record<string, string>;
        brand?: string;
        basePrice: number;
        weight?: number;
        volume?: number;
        categoryId?: string;
            itemNumber?: string;
            isRecommended?: boolean;
            isTemporary?: boolean;
            visibilityStatus?: string;
            updatedAt?: string;
            storageCondition?: 'AMBIENT'|'CHILLED';
        orderMethod?: 'PRE_ORDER'|'DIRECT_BUY';
        merchantSkus?:Record<string,string>;
        mediaGallery?: { url: string; title?: Record<string, string>; type: string; visible?: boolean; sourceUrl?: string; sourceDomain?: string; sourceType?: string }[];
        attributes?: Record<string, string>;
        priceTiers?: PriceTier[];
    };
    displayName: string;
    displayDescription: string;
    reconciledQuantity?: number;
    reconciledTripId?: number;
    allocatedBusinessIds?: string[];
    onboardingTrace?: {
        inputSampleId?: string;
        recognitionSummary?: string;
        sourceDomains?: string[];
        resultDecision?: string;
        finalProductId?: string;
    };
};

export type ProcurementHudStats = {
    tripId: number;
    totalEstimatedProfit: number;
    currentPurchasedAmount: number;
    currentFxRate: number;
    referenceFxRate: number;
    totalTripExpenses: number;
    currentWeight: number;
    currentVolume: number;
    categoryCompletionPercent: Record<string, number>;
    partnerShares: PartnerProfitShare[];
};

export type TripExpense = {
    id: number;
    tripId: number;
    cost: number;
    category: string;
    receiptThumbnailUrl?: string;
    ocrStatus?: string;
    createdAt: string;
};

export type PartnerProfitShare = {
    partnerRole: string;
    ratioPercent: number;
    amount: number;
};

export type ProfitSharingConfig = {
    tripId: number;
    purchaserRatioPercent: number;
    promoterRatioPercent: number;
    shares: PartnerProfitShare[];
};

export type LogisticsTracking = {
    id: number;
    tripId: number;
    trackingNumber: string;
    channel: string;
    provider: string;
    status: string;
    lastMessage: string;
    settlementReminderTriggered: boolean;
    lastCheckedAt: string;
};

export type ManualReconcileResponse = {
    skuId: string;
    fromBusinessId: string;
    toBusinessId: string;
    transferredQuantity: number;
};

export type CustomerBalanceLedgerEntry = {
    tripId: number;
    businessId: string;
    customerId: number;
    customerName?: string;
    totalReceivable: number;
    paidDeposit: number;
    outstandingBalance: number;
    amountDueThisTrip?: number;
    amountReceivedThisTrip?: number;
    amountPendingThisTrip?: number;
    balanceBeforeCarryForward?: number;
    balanceAfterCarryForward?: number;
    settlementStatus: string;
    deliveryStatus?: string;
    deliveryAddressSummary?: string;
    deliveryAddressSource?:'ORDER_SNAPSHOT'|'CURRENT_PROFILE_LEGACY_FALLBACK';
    deliveryContactName?: string;
    deliveryContactPhone?: string;
    deliveryLatitude?: number;
    deliveryLongitude?: number;
    settlementFrozen: boolean;
    settlementFreezeStage: string;
    settlementFreezeReason: string;
    receiptConfirmedAt?: string;
    receiptConfirmedBy?: string;
    billingConfirmedAt?: string;
    billingConfirmedBy?: string;
    paymentRecords?: CustomerPaymentRecord[];
    orderLines: {
        snapshot?:import('./components/OrderProductIdentity').OrderIdentity;
        skuId: string;
        itemName: string;
    names?:Record<string,string>;currency?:string;priceRevision?:number;
        orderedQuantity: number;
        unitPrice: number;
        purchasedQuantity: number;
        differenceNote: string;
    }[];
};

export type ProcurementReceipt = {
    id: number;
    tripId: number;
    fileName?: string;
    originalImageUrl?: string;
    thumbnailUrl?: string;
    processingStatus: string;
    uploadedAt: string;
    updatedAt?: string;
    reconciliationResult: {
        recognitionMode?: string;
        recognitionStatus?: string;
        summary?: string;
        merchantName?: string;
        receiptDate?: string;
        currency?: string;
        confidence?: number;
        reviewStatus?: string;
        reviewedBy?: string;
        reviewedAt?: string;
        trace?: {
            provider?: string;
            activeProvider?: string;
            model?: string;
            stage?: string;
            latencyMs?: number;
            errorCode?: string;
            errorMessage?: string;
            fallbackReason?: string;
            retryCount?: number;
            attemptNo?: number;
            inputRef?: string;
            outputRef?: string;
            status?: string;
            createdAt?: string;
            updatedAt?: string;
        };
        traceHistory?: Array<Record<string, any>>;
        receiptItems: Array<Record<string, any>>;
        matchedOrderLines: Array<Record<string, any>>;
        unmatchedReceiptItems: Array<Record<string, any>>;
        missingOrderedItems: Array<Record<string, any>>;
        selfUseItems: Array<Record<string, any>>;
        [key: string]: any;
    };
    rawRecognitionResult?: Record<string, any>;
    manualReconciliationResult?: Record<string, any>;
};

export type CustomerPaymentRecord = {
    id: number;
    tripId: number;
    businessId: string;
    customerId: number;
    amount: number;
    paymentMethod: string;
    note?: string;
    createdAt: string;
    operator?: string;
};

export type CustomerBalanceSummary = {
    customerId: number;
    currentBalance: number;
};

export type ProcurementItemResponse = {
    skuId: string;
    itemName: string;
    names?:Record<string,string>;currency?:string;priceRevision?:number;
    totalQuantity: number;
    purchasedQuantity: number;
    unitPrice: number;
    businessIds: string[];
};

export type PickingChecklistItem = {
    snapshot?:import('./components/OrderProductIdentity').OrderIdentity;
    skuId: string;
    itemName: string;
    names?:Record<string,string>;currency?:string;priceRevision?:number;
    orderedQuantity: number;
    pickedQuantity: number;
    checked: boolean;
    labels: string[];
};

export type PickingChecklist = {
    businessId: string;
    customerId: number;
    customerName?: string;
    deliveryStatus: string;
    addressSummary?: string;
    readyForDelivery: boolean;
    items: PickingChecklistItem[];
};

export type DeliveryPreparation = {
    businessId: string;
    customerId: number;
    customerName?: string;
    deliveryStatus: string;
    addressSummary?: string;
    contactName?: string;
    contactPhone?: string;
    latitude?: number;
    longitude?: number;
    totalPickItems: number;
    pickedItems: number;
};

export type ProcurementDeficitItemResponse = {
    snapshots?:import('./components/OrderProductIdentity').OrderIdentity[];
    skuId: string;
    itemName: string;
    names?:Record<string,string>;currency?:string;priceRevision?:number;
    deficitQuantity: number;
    completionPercent: number;
    priority: string;
    isTemporary: boolean;
    visibilityStatus: string;
};

export type ChatImageFlowStatus =
    | 'PENDING_CONFIRMATION'
    | 'MATCHED_EXISTING_PRODUCT'
    | 'CANDIDATE_SELECTED'
    | 'TEMP_PRODUCT_CREATED'
    | 'PUBLISHED_TO_MARKET'
    | 'PUBLISH_FAILED';

export type ChatRecoveryAction =
    | 'RETRY_PUBLISH'
    | 'REQUEST_ATTACHMENT_REUPLOAD'
    | 'RETRY_IMAGE_SCAN';

export type ChatCandidateSummary = {
    brand?: string;
    categoryId?: string;
    matchedFragments?: string[];
    aliasSources?: string[];
    presentedCount?: number;
    rejectedCount?: number;
};

export type ChatCandidateAudit = {
    decision: 'EXACT_MATCH' | 'SELECTED_CANDIDATE' | 'CREATED_TEMP_PRODUCT';
    selectedProductId?: string;
    recommendedProductIds?: string[];
    rejectedProductIds?: string[];
    selectedReason?: string;
    confirmedAt: string;
    reviewedBy?: string;
    triggerEntry?: string;
    publishedAt?: string;
};

export type ChatMessageMetadata = {
    conversationType?: 'PRIVATE' | 'ORDER' | 'TRIP';
    source?: 'CHAT_WIDGET' | 'SYSTEM';
    orderId?: number | null;
    tripId?: number | null;
    relatedOrderId?: number | null;
    relatedTripId?: number | null;
    url?: string;
    attachmentUrl?: string;
    attachmentName?: string;
    productId?: string;
    productName?: string;
    itemNumber?: string;
    visibilityStatus?: string;
    isTemporary?: boolean;
    existingProductFound?: boolean;
    matchedBy?: string;
    imageFlowStatus?: ChatImageFlowStatus;
    recoveryAction?: ChatRecoveryAction;
    decisionAt?: string;
    publishedAt?: string;
    operatorId?: string;
    auditVersion?: string;
    candidateSelectionResult?: string;
    candidateAudit?: ChatCandidateAudit;
    candidateSummary?: ChatCandidateSummary;
    candidateReason?: string;
    candidateReasons?: string[];
    clientMessageId?: string;
    deliveryState?: 'PENDING' | 'QUEUED' | 'FAILED';
    productSnapshot?: {
        productId?: string;
        productName?: string;
        itemNumber?: string;
        visibilityStatus?: string;
        summary?: string;
    };
    [key: string]: any;
};

export type ChatMessage = {
    id?: number;
    orderId?: number | null;
    tripId?: number | null;
    senderId: string;
    recipientId: string;
    content: string;
    type: 'TEXT' | 'IMAGE' | 'SYSTEM';
    metadata?: ChatMessageMetadata;
    createdAt?: string;
};

export type ChatConversationSlice = {
    messages: ChatMessage[];
    nextCursor: number | null;
    hasMore: boolean;
};

export type AiProductCandidate = {
    productId: string;
    displayName: string;
    itemNumber?: string;
    matchReason: string;
    matchSignals?: string[];
    score?: number;
    brand?: string;
    categoryId?: string;
    matchedFragments?: string[];
    aliasSources?: string[];
};

export type WalletSummary = {
    partnerId: string;
    balance: number;
    currency: string;
    updatedAt: string;
};

export type WalletTransaction = {
    id: number;
    partnerId: string;
    amount: number;
    type: string;
    tripId: number;
    createdAt: string;
};

export type ProductPatch = Partial<{
    merchantBasis:ProductBasis;
    cartEnabled: boolean;
    name: Record<string, string | null>;
    description: Record<string, string | null>;
    brand: string;
    basePrice: number;
    weight: number;
    volume: number;
    mediaGallery: { url: string; title?: Record<string, string>; type: string; visible?: boolean }[];
    storageCondition: string;
    orderMethod: string;
    categoryId: string;
    attributes: Record<string, string | number>;
    itemNumber: string;
    merchantSkus: Record<string, string>;
    priceTiers: PriceTier[];
    isRecommended: boolean;
    isTemporary: boolean;
    visibilityStatus: string;
    categoryNodeIds: string[];
    primaryCategoryNodeId: string | null;
    categoryRevision: number;
}>;

export type FinancialAuditLog = {
    id: number;
    tripId: number;
    actionType: string;
    operatorName: string;
    originalValue: string;
    modifiedValue: string;
    previousHash: string;
    currentHash: string;
    createdAt: string;
};

const fallbackStockCategories: MobileCategory[] = [
// ... (rest of file)
    {
        id: 'cat-1001',
        name: { 'zh-CN': '服装', 'ja-JP': '衣料品', 'en-US': 'Clothing' },
        description: { 'zh-CN': '服装类商品', 'ja-JP': '衣料品カテゴリ', 'en-US': 'Clothing products' },
        attributeTemplate: [
            { key: 'size', labelKey: 'stock.dynamic.size', type: 'select', options: ['XS', 'S', 'M', 'L', 'XL'] },
            { key: 'material', labelKey: 'stock.dynamic.material', type: 'text' },
            { key: 'color', labelKey: 'stock.dynamic.color', type: 'text' }
        ]
    },
    {
        id: 'cat-1000',
        name: { 'zh-CN': '食品', 'ja-JP': '食品', 'en-US': 'Food' },
        description: { 'zh-CN': '食品类商品', 'ja-JP': '食品カテゴリ', 'en-US': 'Food products' },
        attributeTemplate: [
            { key: 'shelfLifeDays', labelKey: 'stock.dynamic.shelf_life_days', type: 'number' },
            { key: 'storageTemp', labelKey: 'stock.dynamic.storage_temp', type: 'text' },
            { key: 'flavor', labelKey: 'stock.dynamic.flavor', type: 'text' }
        ]
    }
];

const fallback = {
    metrics: { users: 2, trips: 1, orders: 1, gmV: 65, orderStatusCounts: { CONFIRMED: 1 } },
    trips: [
        {
            id: 2000,
            agentId: 1000,
            deliveryArea: 'Shanghai',
            deliveryDate: new Date().toISOString().slice(0, 10),
            executionDate: new Date().toISOString().slice(0, 10),
            status: 'PUBLISHED'
        }
    ],
    orders: [
        {
            id: 3000,
            businessId: '20260117001',
            customerId: 1001,
            tripId: 2000,
            status: 'CONFIRMED',
            paymentMethod: 'ALIPAY',
            paymentStatus: 'UNPAID',
            totalAmount: 65,
            lines: [
                {
                    skuId: 'SKU001',
                    itemName: 'Matcha Kit',
                    quantity: 2,
                    unitPrice: 32.5
                }
            ]
        }
    ],
    users: [
        {
            id: 1000,
            name: 'Aiko Tan',
            roles: ['AGENT' as const],
            rating: 4.8,
            phone: '+81-90-1000-0000',
            email: 'aiko@bobbuy.test',
            note: 'Primary procurement coordinator',
            defaultAddress: {
                contactName: 'Aiko Tan',
                phone: '+81-90-1000-0000',
                countryRegion: 'Japan',
                city: 'Tokyo',
                addressLine: 'Shibuya 1-2-3',
                postalCode: '150-0002'
            },
            socialAccounts: [{ platform: 'LINE', handle: '@aiko-tan', displayName: 'Aiko Tan', verified: false, note: 'Registration only' }]
        },
        {
            id: 1001,
            name: 'Chen Li',
            roles: ['CUSTOMER' as const],
            rating: 4.6,
            phone: '+86-138-0000-0001',
            email: 'chen.li@bobbuy.test',
            note: 'Prefers pickup at station',
            defaultAddress: {
                contactName: 'Chen Li',
                phone: '+86-138-0000-0001',
                countryRegion: 'China',
                city: 'Shanghai',
                addressLine: 'Pudong Century Ave 88',
                postalCode: '200120'
            },
            socialAccounts: [{ platform: 'WeChat', handle: 'chen-li-1001', displayName: 'Chen Li', verified: false, note: 'Registration only' }]
        }
    ],
    stockCategories: fallbackStockCategories,
    products: [
        {
            product: {
                id: 'prd-1000',
                name: { 'zh-CN': 'Organic Milk', 'ja-JP': 'Organic Milk', 'en-US': 'Organic Milk' },
                description: { 'zh-CN': 'Fresh milk', 'ja-JP': 'Fresh milk', 'en-US': 'Fresh milk' },
                brand: 'BOBBuy Select',
                basePrice: 12.99,
                categoryId: 'cat-1000',
                itemNumber: 'SKU-20934',
                mediaGallery: []
            },
            displayName: 'Organic Milk',
            displayDescription: 'Fresh milk'
        },
        {
            product: {
                id: 'prd-1001',
                name: { 'zh-CN': 'Fresh Spinach', 'ja-JP': 'Fresh Spinach', 'en-US': 'Fresh Spinach' },
                description: { 'zh-CN': 'Leafy greens', 'ja-JP': 'Leafy greens', 'en-US': 'Leafy greens' },
                brand: 'BOBBuy Select',
                basePrice: 4.49,
                categoryId: 'cat-1000',
                itemNumber: 'SKU-88210',
                mediaGallery: []
            },
            displayName: 'Fresh Spinach',
            displayDescription: 'Leafy greens'
        }
    ] as MobileProductResponse[],
    walletSummary: {
        partnerId: 'PURCHASER',
        balance: 1250.5,
        currency: 'CNY',
        updatedAt: new Date().toISOString()
    } as WalletSummary,
    walletTransactions: [
        {
            id: 9000,
            partnerId: 'PURCHASER',
            amount: 45.2,
            type: 'TRIP_PAYOUT',
            tripId: 2000,
            createdAt: new Date().toISOString()
        }
    ] as WalletTransaction[]
};

type ApiResponse<T> = {
    status: 'success' | 'error';
    data?: T;
    meta?: { total?: number };
};

type ApiErrorResponse = {
    status: 'error';
    errorCode?: string;
    code?: string;
    message?: string;
    conditions?: PublicationCondition[];
};

export type AuthSessionResponse = {
    accessToken: string;
    accessTokenExpiresAt: string;
    refreshTokenExpiresAt: string;
    user: AuthenticatedUser;
};

type RequestOptions = {
    includeAccessToken?: boolean;
    includeCsrfToken?: boolean;
    retryOnUnauthorized?: boolean;
    withJsonContentType?: boolean;
};

let refreshSessionPromise: Promise<AuthSessionResponse | null> | null = null;

const genericErrorMessage = () => translate(getStoredLocale(), 'errors.request_failed');

const isMockApiEnabled = () =>
    typeof window !== 'undefined' && window.localStorage.getItem('bobbuy_enable_mock_api') === 'true';

function createRequestHeaders(
    initHeaders?: HeadersInit,
    withJsonContentType = false,
    includeAccessToken = true,
    includeCsrfToken = false
): Headers {
    const headers = new Headers(initHeaders);
    if (!headers.has('Accept-Language')) {
        headers.set('Accept-Language', getStoredLocale());
    }
    if (includeCsrfToken && !headers.has('X-BOBBUY-CSRF-TOKEN')) {
        const csrfToken = getStoredCsrfToken();
        if (csrfToken) {
            headers.set('X-BOBBUY-CSRF-TOKEN', csrfToken);
        }
    }
    const accessToken = includeAccessToken ? getStoredAccessToken() : null;
    if (accessToken && !headers.has('Authorization')) {
        headers.set('Authorization', `Bearer ${accessToken}`);
    } else if (!accessToken) {
        const injectedRole = getTestInjectedRole();
        if (injectedRole) {
            headers.set('X-BOBBUY-ROLE', injectedRole);
        }
        const injectedUser = getTestInjectedUser();
        if (injectedUser) {
            headers.set('X-BOBBUY-USER', injectedUser);
        }
    }
    if (withJsonContentType && !headers.has('Content-Type')) {
        headers.set('Content-Type', 'application/json');
    }
    return headers;
}

function isAuthEndpoint(url: string) {
    return url === '/api/auth/login' || url === '/api/auth/refresh' || url === '/api/auth/logout';
}

export async function authorizedFetch(url: string, init?: RequestInit, options?: RequestOptions): Promise<Response> {
    const requestOptions = options ?? {};
    const response = await fetch(url, {
        ...init,
        credentials: 'same-origin',
        headers: applyRegionHeaders(url, createRequestHeaders(
            init?.headers,
            requestOptions.withJsonContentType,
            requestOptions.includeAccessToken !== false,
            requestOptions.includeCsrfToken === true
        ))
    });
    if (response.status === 503 && typeof window !== 'undefined' && window.location.pathname.startsWith('/admin/')) {
        void response.clone().json().then(payload => {
            if (payload?.errorCode === 'RELEASE_MAINTENANCE' || payload?.message === 'Release maintenance in progress') {
                window.dispatchEvent(new CustomEvent(maintenanceEvent, {detail: payload.estimatedEnd}));
            }
        }).catch(() => {});
    }
    if (response.status === 401 && requestOptions.retryOnUnauthorized !== false && !isAuthEndpoint(url)) {
        const refreshedSession = await refreshAuthSession();
        if (refreshedSession) {
            return authorizedFetch(url, init, { ...requestOptions, retryOnUnauthorized: false });
        }
    }
    return response;
}

/** Multipart import requests use the same authenticated/refresh path without forcing JSON headers. */
export async function authenticatedFormPost<T>(url:string, body:FormData):Promise<T>{
    const response=await authorizedFetch(url,{method:'POST',body});
    if(!response.ok)throw new Error(await parseErrorMessage(response));
    return parseSuccessPayload<T>(response);
}
export async function authenticatedPost<T>(url:string):Promise<T>{
    const response=await authorizedFetch(url,{method:'POST'});
    if(!response.ok)throw new Error(await parseErrorMessage(response));
    return parseSuccessPayload<T>(response);
}
export async function authenticatedDownload(url:string, filename:string):Promise<void>{
    const response=await authorizedFetch(url);
    if(!response.ok)throw new Error(await parseErrorMessage(response));
    const href=URL.createObjectURL(await response.blob());
    const link=document.createElement('a');link.href=href;link.download=filename;link.click();URL.revokeObjectURL(href);
}

async function parseSuccessPayload<T>(response: Response, fallbackValue?: T): Promise<T> {
    const payload = (await response.json()) as ApiResponse<T> | T;
    if (typeof payload === 'object' && payload !== null && 'status' in payload && 'data' in payload) {
        if (payload.data !== undefined) {
            return payload.data as T;
        }
        if (fallbackValue !== undefined && isMockApiEnabled()) {
            return fallbackValue;
        }
        throw new Error(genericErrorMessage());
    }
    return payload as T;
}

export async function refreshAuthSession(): Promise<AuthSessionResponse | null> {
    if (refreshSessionPromise) {
        return refreshSessionPromise;
    }
    refreshSessionPromise = (async () => {
        try {
            const response = await fetch('/api/auth/refresh', {
                method: 'POST',
                credentials: 'same-origin',
                headers: createRequestHeaders(undefined, false, false, true)
            });
            if (!response.ok) {
                clearAuthSession();
                return null;
            }
            const session = await parseSuccessPayload<AuthSessionResponse>(response);
            storeAuthSession(session);
            return session;
        } catch {
            clearAuthSession();
            return null;
        }
    })().finally(() => {
        refreshSessionPromise = null;
    });
    return refreshSessionPromise;
}

async function parseErrorMessage(response: Response, requestUrl = ''): Promise<string> {
    const gated = accountGateMessage(requestUrl || response.url, response.status);
    if (gated) return gated;
    if ([502, 504].includes(response.status)) {
        return translate(getStoredLocale(), 'maintenance.title');
    }
    try {
        const payload = (await response.json()) as ApiErrorResponse;
        if (![401, 403].includes(response.status) && (payload?.errorCode === 'RELEASE_MAINTENANCE' || payload?.message === 'Release maintenance in progress')) {
            return translate(getStoredLocale(), 'maintenance.title');
        }
        if (payload?.code && payload.code.startsWith('CART_')) {
            const key = 'purchase.err.' + payload.code;
            const translated = translate(getStoredLocale(), key);
            return translated === key ? translate(getStoredLocale(), 'purchase.failed') : translated;
        }
        if (payload?.message) {
            if(payload.message.startsWith('onboarding.')||payload.message.startsWith('master.'))return translate(getStoredLocale(),payload.message);
            // Only server error copy is screened. Never rewrite user content or request values.
            if (/(?:[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}|\bWEB-\d+-|\b(?:draft|multi)-[\w-]+|-split-\d+|\b(?:business|order|trip|request|product|operation)Id\s*[:=]|\/api\/)/i.test(payload.message)) {
                return genericErrorMessage();
            }
            return payload.message;
        }
    } catch {
        if (response.status === 503) {
            return translate(getStoredLocale(), 'maintenance.title');
        }
    }
    return response.statusText || genericErrorMessage();
}

async function fetchJson<T>(url: string, fallbackValue: T, init?: RequestInit): Promise<T> {
    const inlineAdminError = ['/api/admin/users','/api/admin/settings/mail','/api/admin/settings/ai'].includes(url);
    let response: Response;
    try {
        response = await authorizedFetch(url, init);
    } catch (error) {
        console.error(`[API ERROR] FETCH failure at ${url}:`, error);
        if (isMockApiEnabled()) {
            message.warning('[Mock API] Falling back to local sample data.');
            return fallbackValue;
        }
        const detail = error instanceof Error ? error.message : String(error);
        if (/failed to fetch|network error|networkerror/i.test(detail)) {
            throw new Error(translate(getStoredLocale(), 'maintenance.title'));
        }
        if (!inlineAdminError) message.error(detail || genericErrorMessage());
        throw error instanceof Error ? error : new Error(detail || genericErrorMessage());
    }
    if (!response.ok) {
        if (response.status === 401) {
            clearAuthSession();
        }
        const errorMessage = response.status === 503
            ? translate(getStoredLocale(), 'maintenance.title')
            : await parseErrorMessage(response);
        if (!inlineAdminError && ([401, 403].includes(response.status) || errorMessage !== translate(getStoredLocale(), 'maintenance.title'))) {
            message.error(errorMessage);
        }
        if (isMockApiEnabled()) {
            return fallbackValue;
        }
        throw new Error(errorMessage);
    }
    return parseSuccessPayload(response, fallbackValue);
}

type JsonWriteOptions = RequestOptions & { notifyOnError?: boolean };

async function postJson<TResponse, TBody>(url: string, body: TBody, options?: JsonWriteOptions): Promise<TResponse> {
    const response = await authorizedFetch(url, {
        method: 'POST',
        body: JSON.stringify(body)
    }, { ...options, withJsonContentType: true });
    if (!response.ok) {
        if (response.status === 401) {
            clearAuthSession();
        }
        const errorMessage = await parseErrorMessage(response, url);
        if (options?.notifyOnError !== false) {
            console.error(`[API ERROR] POST failure at ${url} (Status: ${response.status})`);
            message.error(errorMessage);
        }
        throw new Error(errorMessage);
    }
    return parseSuccessPayload(response);
}

async function customerAmendmentRequest(orderId:number,input?:CustomerAmendmentInput):Promise<CustomerAmendmentView> {
    const response=await authorizedFetch(`/api/customer/orders/${orderId}/amendment`,input?{method:'PATCH',body:JSON.stringify(input)}:undefined,input?{withJsonContentType:true}:undefined);
    if(!response.ok) {
        if(response.status===401)clearAuthSession();
        const error=Object.assign(new Error(await parseErrorMessage(response)),{status:response.status});
        throw error;
    }
    return parseSuccessPayload<CustomerAmendmentView>(response);
}

async function patchJson<TResponse, TBody>(url: string, body: TBody, options?: JsonWriteOptions): Promise<TResponse> {
    const response = await authorizedFetch(url, {
        method: 'PATCH',
        body: JSON.stringify(body)
    }, { ...options, withJsonContentType: true });
    if (!response.ok) {
        if (response.status === 401) {
            clearAuthSession();
        }
        const errorMessage = await parseErrorMessage(response);
        if (options?.notifyOnError !== false) message.error(errorMessage);
        throw new Error(errorMessage);
    }
    return parseSuccessPayload(response);
}

async function putJson<TResponse, TBody>(url: string, body: TBody, options?: JsonWriteOptions): Promise<TResponse> {
    const response = await authorizedFetch(url, {
        method: 'PUT',
        body: JSON.stringify(body)
    }, { ...options, withJsonContentType: true });
    if (!response.ok) {
        if (response.status === 401) {
            clearAuthSession();
        }
        const errorMessage = await parseErrorMessage(response);
        if (options?.notifyOnError !== false) message.error(errorMessage);
        throw new Error(errorMessage);
    }
    return parseSuccessPayload(response);
}

export type PriceTier = {
    tierName: string;
    price: number;
    currency: string;
    agentOnly: boolean;
    note?: string;
    updatedAt?: string;
};

export type AiOnboardingSuggestion = {
    name: string;
    brand?: string;
    description?: string;
    price?: number;
    categoryId?: string;
    itemNumber?: string;
    storageCondition?: string;
    orderMethod?: string;
    mediaGallery?: { url: string; title?: Record<string, string>; type: string; visible?: boolean; sourceUrl?: string; sourceDomain?: string; sourceType?: string }[];
    attributes?: Record<string, string>;
    existingProductFound?: boolean;
    existingProductId?: string;
    similarProductCandidates?: AiProductCandidate[];
    visibilityStatus?: string;
    detectedPriceTiers?: PriceTier[];
    originalPhotoBase64?: string;
    inputSampleId?: string;
    recognitionSummary?: string;
    sourceDomains?: string[];
    rejectedSourceDomains?: string[];
    sourcePolicyVersion?: string;
    trace?: {
        inputSampleId?: string;
        recognitionSummary?: string;
        sourceDomains?: string[];
        resultDecision?: string;
        finalProductId?: string;
        provider?: string;
        activeProvider?: string;
        model?: string;
        stage?: string;
        latencyMs?: number;
        errorCode?: string;
        errorMessage?: string;
        fallbackReason?: string;
        retryCount?: number;
        attemptNo?: number;
        inputRef?: string;
        outputRef?: string;
        recognitionStatus?: string;
        manualReviewRequired?: boolean;
        createdAt?: string;
        updatedAt?: string;
        events?: Array<Record<string, any>>;
    };
    matchScore?: number;
    semanticReasoning?: string;
    fieldDiffs?: {
        field: string;
        label: string;
        oldValue?: string;
        newValue?: string;
        different: boolean;
        identityField: boolean;
    }[];
    verificationTarget?: {
        productId: string;
        displayName: string;
        mediaGallery?: { url: string; title?: Record<string, string>; type: string; visible?: boolean; sourceUrl?: string; sourceDomain?: string; sourceType?: string }[];
    };
};

export type RecommendationSummary = { id: number; title: string; published: boolean; version: number; updatedAt: string; publishedAt?: string; publisherName?: string; coverImageUrl?: string; merchantId?:number;articleTitles?:Record<string,string>;issueDate?:string|null;issueDateSource?:'REVIEWED_SOURCE'|'UNKNOWN' };
export type ReferenceOfferContext={supplierKey?:string;channel?:'COSTCO_WAREHOUSE'|'COSTCO_ONLINE';variantKey?:string;sourceMessageKey?:string;sourceUrl?:string;activityStart?:string|null;activityEnd?:string|null;activityApplies?:boolean;windowEvidence?:string;startSearchComplete?:boolean};
export type RepairField={field:string;currentValue?:string;suggestedValue?:string;displayValue?:string;evidence?:string;unresolvedReason?:string;overwrite:boolean};
export type SourceRepairPreview={postId:number;version:number;items:{itemId:number;itemName?:string;productId?:string;itemVersion:number;productVersion?:number;fields:RepairField[]}[]};
export type LocaleRepairSuggestion={productId:string;productName?:string;productVersion:number;field:'name'|'specification';locale:string;sourceLocale?:string;sourceText?:string;suggestion?:string;error?:string;aiSuggested:boolean};
export type LocaleRepairPreview={postId:number;version:number;suggestions:LocaleRepairSuggestion[]};
export type ReferenceResolution={state:string;amount:number|null;itemIds:number[];unknownWindows:number};
export type RecommendationFacts = { brand?:string|null;model?:string|null;packaging?:string|null;specification?:string|null; name: string; itemNumber?: string | null; referencePrice?: number | null; originalPrice?: number | null; discountAmount?: number | null; priceUnit?: string | null; offerStart?: string | null; offerEnd?: string | null; couponStart?: string | null; couponEnd?: string | null; offerNotes?: string | null;referenceContext?:ReferenceOfferContext|null;referenceQuote?:ReferenceResolution;priceChange?:PriceChangeView|null };
export type RecommendationLabel = {id:string;name:Record<string,string>};
export type RecommendationText={name:string;specification?:string|null;description?:string|null;offerNotes?:string|null};
export type LocalizationRow={itemId:number;sourceHash:string;specification?:string|null;description?:string|null;translations:Record<string,RecommendationText>};
export type ProductSale={amount:number;currency:string;unit:string;validFrom?:string|null;validThrough?:string|null;revision:number;enabled:boolean};
export type SaleReview={itemId:number;amount:number;currency:string;unit:string;validFrom?:string|null;validThrough?:string|null;revision:number;replaceExisting:boolean;enabled:boolean;reason:string};
export type RecommendationPicture={id:string;url:string;hash:string;sourceUrl:string;assetKey:string;label:string};
export type RecommendationPublicationInput={requestId:string;version:number;productVersion:number;sourceHash:string;reviewed:true};
export type PublicationCondition={code:string;message:string;target:'SOURCE_CONTEXT'|'PRODUCT_MASTER'|'ITEM_TRANSLATION'|'ARTICLE'|'REVIEW'};
export type RecommendationItem = RecommendationFacts & {publicationState?:'PENDING'|'PUBLISHED';publicationReviewHash?:string;publicationProductVersion?:number|null;publicationLegacy?:boolean;publishedAt?:string;catalogDriven?:boolean;sourceFacts?:{name:string;itemNumber?:string|null;specification?:string|null;description?:string|null;translations:Record<string,RecommendationText>;translationSource:string};brand?:string|null;model?:string|null;packaging?:string|null;gallery?:RecommendationPicture[];specification?:string|null;description?:string|null;translations?:Record<string,RecommendationText>;translationSource?:string;translationStatus?:string; id: number; productId?: string | null; currency?: 'JPY'; imageUrl: string; categoryIds?:string[]; categories?:RecommendationLabel[]; supplierId?:string|null; supplierName?:Record<string,string>|null; showSupplier?:boolean };
export type RecommendationChoice = RecommendationLabel & {editable:boolean};
export type RecommendationAssignment = {itemIds:number[];categoryIds:string[];categoryMode:'add'|'remove'|'replace';updateCategories:boolean;supplierId:string|null;updateSupplier:boolean;showSupplier:boolean;version:number};
export const recommendationTaxonomyApi = {
    options:()=>storeGet<{categories:RecommendationChoice[];suppliers:RecommendationChoice[]}>('/api/merchant/recommendation-taxonomy'),
    category:(id:string|undefined,name:string,locale:string)=>id
        ? putJson<RecommendationChoice,object>('/api/merchant/recommendation-taxonomy/categories/'+id,{name,locale})
        : postJson<RecommendationChoice,object>('/api/merchant/recommendation-taxonomy/categories',{name,locale}),
    assign:(id:number,input:RecommendationAssignment)=>putJson<RecommendationDetail,RecommendationAssignment>(recommendationBase+'/'+id+'/classification',input)
};
export type ArticleText={title:string;body:string;sourceHash:string;reviewedAt:string};
export type ArticleRevisionLocale='ja-JP'|'zh-CN'|'zh-TW'|'en-US';
export type ArticleRevisionArticles=Record<ArticleRevisionLocale,{title:string;body:string}>;
export type ArticleRevisionInput={requestId:string;version:number;sourceHash:string;reviewed:true;articles:ArticleRevisionArticles};
export type ArticleRevisionReceipt={detail:RecommendationDetail;requestId:string;previousSourceHash:string;articleSourceHash:string;appliedVersion:number;replayed:boolean;current:boolean};
export type ServiceTerms = {title:string;description:string;eligibility:string;regions:string;restrictions:string;cancellation:string;benefits:string[]};
export type ServiceFee = {key:string;amount:number|null;descriptions:Record<string,string>;kind?:'FIXED'|'CONDITIONAL'|null};
export type ServicePackage = {key:string;terms:Record<string,{name:string;scope:string}>;originalPrice:number|null;price:number|null};
export type ServiceOffer = {sourceUrl:string|null;sourceText:string|null;provider:string;staff:number|null;hours:number|null;originalPrice:number|null;price:number|null;currency:'JPY';taxIncluded:boolean;fees:ServiceFee[];noExtraFees:boolean;applicationStart:string|null;applicationEnd:string|null;serviceStart:string|null;serviceEnd:string|null;terms:Record<string,ServiceTerms>;costsReviewed:boolean;windowsReviewed:boolean;reviewed:boolean;basis?:'STAFF_HOURS'|'TASK_PACKAGES'|null;packages?:ServicePackage[]|null};
export type RecommendationDetail = { post: RecommendationSummary; body: string; items: RecommendationItem[];articleSourceLocale?:string|null;articleSourceHash?:string;articleTranslations?:Record<string,ArticleText>;serviceOffer?:ServiceOffer|null };
const recommendationBase = '/api/merchant/recommendations';
export type CatalogMedia={url:string;type:string;title:Record<string,string>;visible:boolean;sha256?:string|null;sourceUrl?:string|null;sourceDomain?:string|null;sourceType?:string|null};
export type CatalogInput={merchantBasis?:ProductBasis;productId:string;version:number;name:Record<string,string>;description:Record<string,string>;itemNumber?:string|null;brand?:string|null;managementNote?:string|null;specification:Record<string,string>;model?:string|null;packaging?:string|null;categoryIds:string[];supplierId?:string|null;defaultImageSourceUrl?:string|null;gallery:CatalogMedia[];translationsReviewed:boolean};
export type CatalogProposal={value:CatalogInput;changes:string[];warnings:string[];translationOnly?:boolean};
export type PriceChangeView={documentId:number;documentNumber:string;type:'PROMOTION'|'TEMPORARY'|'PERMANENT';state:string;startsAt?:string|null;endsAt?:string|null;amount:number|null;beforeAmount:number|null;effectiveAmount:number|null;promotion:boolean};
export type PriceAdjustmentLine={id?:number;productId:string|null;amount:number|null;beforeAmount:number|null;unit:string|null;referenceItemId?:number|null};
export type PriceAdjustment={id:number;version:number;documentNumber:string;type:'PROMOTION'|'TEMPORARY'|'PERMANENT';channel:string;currency:string;lines:PriceAdjustmentLine[];startsAt:string|null;endsAt:string|null;status:'DRAFT'|'APPROVED'|'CANCELLED';sourceNote:string;createdBy:number;createdAt:string;updatedAt:string;approvedAt?:string;cancelledAt?:string;cancellationReason?:string;evidence:Record<string,unknown>};
export type PricingInput={channel:string;currency:string;amount:number;startsAt:string;endsAt:string|null;sourceNote:string;version:number;type:PriceAdjustment['type'];unit?:string;beforeAmount?:number};
export type PriceDocumentInput={channel:string;currency:string;type:PriceAdjustment['type'];startsAt:string|null;endsAt:string|null;reason:string;version:number;lines:{productId:string;amount:number;beforeAmount?:number|null;unit:string}[]};
export type PriceDocumentEntry={value:PriceAdjustment;state:string};
export type PriceDocumentProduct={id:string;itemNumber?:string|null;name:Record<string,string>;currency:string;unit?:string|null};
export type CancellationPreview={version:number;token:string;impacts:{productId:string;regularAfter:number|null;amountAfter:number|null;currency:string;unit:string}[]};
export const priceDocumentApi={
 previewCancellation:(id:number)=>storeGet<CancellationPreview>('/api/merchant/price-adjustments/'+id+'/cancellation-preview'),
 cancelReviewed:(id:number,preview:CancellationPreview,reason:string)=>postJson<PriceDocumentEntry,object>('/api/merchant/price-adjustments/'+id+'/cancel-reviewed',{version:preview.version,token:preview.token,confirmed:true,reason}),
 list:()=>storeGet<PriceDocumentEntry[]>('/api/merchant/price-adjustments'),
 products:()=>storeGet<PriceDocumentProduct[]>('/api/merchant/price-adjustments/products'),
 save:(value:PriceDocumentInput,id?:number)=>id?putJson<PriceDocumentEntry,object>('/api/merchant/price-adjustments/'+id,value):postJson<PriceDocumentEntry,object>('/api/merchant/price-adjustments',value),
 act:(value:PriceAdjustment,action:'approve'|'cancel',reason:string)=>postJson<PriceDocumentEntry,object>('/api/merchant/price-adjustments/'+value.id+'/'+action,{version:value.version,confirmed:true,reason})
};
export type PricingSheet={productId:string;regular:ProductSale|null;visibility:string;orderMethod:string;now:string;timezone:string;effective:{amount:number;currency:string;unit:string;regularAmount:number;adjustmentId?:number}|null;history:{value:PriceAdjustment;state:string}[]};
export const productPricingApi={
 correctUnit:(id:string,value:{revision:number;amount:number;currency:string;unit:string;documents:Record<number,number>;reason:string})=>postJson<PricingSheet,object>('/api/merchant/product-pricing/'+encodeURIComponent(id)+'/unit-correction',{...value,confirmed:true}),
 get:(id:string)=>storeGet<PricingSheet>('/api/merchant/product-pricing/'+encodeURIComponent(id)),
 draft:(id:string,value:PricingInput,adjustmentId?:number)=>adjustmentId?putJson<PricingSheet,object>('/api/merchant/product-pricing/'+encodeURIComponent(id)+'/adjustments/'+adjustmentId,value):postJson<PricingSheet,object>('/api/merchant/product-pricing/'+encodeURIComponent(id)+'/adjustments',value),
 approve:(id:string,adjustment:PriceAdjustment)=>postJson<PricingSheet,object>('/api/merchant/product-pricing/'+encodeURIComponent(id)+'/adjustments/'+adjustment.id+'/approve',{version:adjustment.version,confirmed:true}),
 cancel:(id:string,adjustment:PriceAdjustment)=>postJson<PricingSheet,object>('/api/merchant/product-pricing/'+encodeURIComponent(id)+'/adjustments/'+adjustment.id+'/cancel',{version:adjustment.version,confirmed:true}),
 regular:(id:string,value:Omit<ProductSale,'reviewedBy'|'reviewedAt'>&{reason:string})=>putJson<PricingSheet,object>('/api/merchant/product-pricing/'+encodeURIComponent(id)+'/regular',{...value,confirmed:true,replaceExisting:true})
};
export type ProductReviewValue={stars:number|null;comment:string;version:number;updatedAt:string|null};
export type ProductReviewSummary={average:number|null;count:number;sum:number;distribution:{stars:number;count:number}[]};
export type ProductReviewEntry={id:number;stars:number;comment:string;updatedAt:string};
export const productReviewApi={
 get:(id:string)=>storeGet<ProductReviewValue>('/api/product-reviews/'+encodeURIComponent(id)+'/mine'),
 save:(id:string,input:Pick<ProductReviewValue,'stars'|'comment'|'version'>)=>putJson<ProductReviewValue,object>('/api/product-reviews/'+encodeURIComponent(id)+'/mine',input),
 summary:(id:string)=>storeGet<ProductReviewSummary>('/api/storefront/product-reviews/'+encodeURIComponent(id)),
 comments:(id:string,page=0)=>storeGet<{items:ProductReviewEntry[];hasNext:boolean}>('/api/storefront/product-reviews/'+encodeURIComponent(id)+'/comments?page='+page)
};
export const productCatalogApi={
 audit:()=>storeGet<unknown[]>('/api/merchant/product-catalog/audit'),
 restore:(id:string,checkpointId:string,version:number)=>postJson<{value:CatalogInput;canonical:boolean;sourceItemIds:number[];recoveryId?:string},object>('/api/merchant/product-catalog/'+encodeURIComponent(id)+'/restore',{checkpointId,version,reviewed:true}),
 get:(id:string)=>storeGet<{value:CatalogInput;canonical:boolean;sourceItemIds:number[];recoveryId?:string}>('/api/merchant/product-catalog/'+encodeURIComponent(id)),
 saveManagementNote:(id:string,previousNote:string|null,note:string)=>putJson<{managementNote:string|null},object>('/api/merchant/product-catalog/'+encodeURIComponent(id)+'/management-note',{previousNote,note}),
 proposals:()=>storeGet<CatalogProposal[]>('/api/merchant/product-catalog'),
 preview:(rows:CatalogInput[])=>postJson<CatalogProposal[],object>('/api/merchant/product-catalog/preview',{rows,reviewed:false}),
 save:(rows:CatalogInput[],translationsOnly=false)=>putJson<{value:CatalogInput;canonical:boolean;sourceItemIds:number[];recoveryId?:string}[],object>('/api/merchant/product-catalog',{rows,reviewed:!translationsOnly,translationsOnly}),
 upload:async(id:string,file:File,sourceUrl:string,label:string,alreadyPrepared=false)=>{const prepared=alreadyPrepared?file:await prepareCatalogImageUpload(file);const form=new FormData();form.set('file',prepared);form.set('sourceUrl',sourceUrl);form.set('label',label);form.set('verified','true');const response=await authorizedFetch('/api/merchant/product-catalog/'+encodeURIComponent(id)+'/images',{method:'POST',body:form});if(!response.ok)throw new Error(await parseErrorMessage(response));return parseSuccessPayload<CatalogMedia>(response);}
};
export type CategoryTreeNode={imageUrl?:string|null;id:string;parentId:string|null;name:Record<string,string>;fullPath:string[];sortOrder:number;productCount:number;deleteBlocked?:boolean};
export const categoryTreeApi={
 uploadImage:async(id:string,file:File)=>{const form=new FormData();form.set('file',await prepareImageUpload(file));const response=await authorizedFetch('/api/category-tree/'+encodeURIComponent(id)+'/image',{method:'POST',body:form});if(!response.ok)throw new Error(await parseErrorMessage(response));return parseSuccessPayload<string>(response);},
 list:()=>storeGet<CategoryTreeNode[]>('/api/category-tree'),
 create:(value:{parentId:string|null;name:Record<string,string>;sortOrder?:number})=>postJson<CategoryTreeNode,object>('/api/category-tree',value),
 update:(id:string,value:{parentId:string|null;name?:Record<string,string>;sortOrder?:number})=>putJson<CategoryTreeNode,object>('/api/category-tree/'+encodeURIComponent(id),value),
 remove:async(id:string)=>{const response=await authorizedFetch('/api/category-tree/'+encodeURIComponent(id),{method:'DELETE'});if(!response.ok)throw new Error(await parseErrorMessage(response));},
    product:(id:string)=>storeGet<{productId:string;categoryNodeId:string|null;categoryNodeIds:string[];revision:number}>('/api/category-tree/products/'+encodeURIComponent(id)),
    assign:(id:string,categoryNodeIds:string[],categoryNodeId:string|null,revision:number)=>putJson<{productId:string;categoryNodeId:string|null;categoryNodeIds:string[];revision:number},object>('/api/category-tree/products/'+encodeURIComponent(id),{productId:id,categoryNodeId,categoryNodeIds,revision})
};
export type CurrencyDefinition={code:string;symbol:string;fractionDigits:number;name:string;saleEnabled:boolean};
export type GeographicArea={code:string;parentCode:string|null;level:1|2|3;name:string;reading:string|null};
export const masterDataApi={
 currencies:()=>storeGet<CurrencyDefinition[]>('/api/merchant/currencies'),
 geographicAreas:(parentCode?:string)=>storeGet<GeographicArea[]>('/api/storefront/geographic-areas'+(parentCode===undefined?'':'?'+new URLSearchParams({parentCode})))
};
async function recommendationMutation<T>(url:string,body:object):Promise<T> {
    const response=await authorizedFetch(url,{method:'POST',body:JSON.stringify(body)},{withJsonContentType:true});
    if(!response.ok){
        if(response.status===401)clearAuthSession();
        let payload:ApiErrorResponse|undefined;try{payload=await response.clone().json() as ApiErrorResponse;}catch{/* Preserve status and generic message. */}
        const conditions=Array.isArray(payload?.conditions)?payload.conditions.filter(value=>value&&typeof value.code==='string'&&typeof value.message==='string'&&typeof value.target==='string'):[];
        throw Object.assign(new Error(payload?.message||await parseErrorMessage(response)),{status:response.status,conditions});
    }
    return parseSuccessPayload<T>(response);
}
function issueDateFailure(status:number,errorCode?:string){return Object.assign(new Error(genericErrorMessage()),{status,errorCode});}
async function requestRecommendationIssueDate<T=RecommendationIssueDateReview>(id:number,accessToken:string,method:'GET'|'PUT'|'POST',input?:Readonly<RecommendationIssueDateRequest>,source?:{sourceRef:string;file?:File}):Promise<T>{
    const current=()=>typeof accessToken==='string'&&!!accessToken&&getStoredAccessToken()===accessToken;
    if(!Number.isSafeInteger(id)||id<1||!current())throw issueDateFailure(409,'SESSION_CHANGED');
    if(method==='PUT'&&(!input||input.reviewed!==true))throw issueDateFailure(400,'INVALID_REQUEST');
    let body:BodyInit|undefined=method==='PUT'?JSON.stringify({issueDate:input!.issueDate,sourceRef:input!.sourceRef,sourceHash:input!.sourceHash,version:input!.version,reviewed:true}):undefined;
    if(source?.file){const form=new FormData();form.set('sourceRef',source.sourceRef);form.set('file',source.file);body=form;}
    const suffix=source?'/source'+(method==='GET'?'?'+new URLSearchParams({sourceRef:source.sourceRef}):''):'';
    // Deliberately bind this operation to its captured token. Never retry a date write through another session.
    const response=await fetch(recommendationBase+'/'+id+'/issue-date'+suffix,{method,credentials:'same-origin',cache:'no-store',headers:{'Accept-Language':getStoredLocale(),Authorization:'Bearer '+accessToken,...(method==='PUT'?{'Content-Type':'application/json'}:{})},body});
    if(!current())throw issueDateFailure(409,'SESSION_CHANGED');
    if(!response.ok){let errorCode:string|undefined;try{const value=await response.json() as {errorCode?:unknown};if(typeof value.errorCode==='string'&&/^[A-Z_]{1,100}$/.test(value.errorCode))errorCode=value.errorCode;}catch{/* Keep the original HTTP status. */}throw issueDateFailure(response.status,errorCode);}
    const value=await response.json() as ApiResponse<T>;
    if(!current())throw issueDateFailure(409,'SESSION_CHANGED');
    if(value?.status!=='success'||!value.data)throw issueDateFailure(200,'INVALID_RESPONSE');
    return value.data;
}
export const recommendationApi = {
    sourceRepairPreview:(id:number,overwrite=false)=>storeGet<SourceRepairPreview>(recommendationBase+'/'+id+'/repairs/source-context?overwrite='+overwrite),
    sourceRepairApply:(id:number,preview:SourceRepairPreview,overwrite=false)=>postJson<SourceRepairPreview,object>(recommendationBase+'/'+id+'/repairs/source-context',{version:preview.version,preview,overwrite,confirmed:true}),
    localeRepairPreview:(id:number)=>postJson<LocaleRepairPreview,object>(recommendationBase+'/'+id+'/repairs/locale-suggestions',{}),
    localeRepairApply:(id:number,version:number,edits:{productId:string;productVersion:number;field:string;locale:string;value:string}[])=>postJson<null,object>(recommendationBase+'/'+id+'/repairs/locale-suggestions/apply',{version,confirmed:true,edits}),
    articleRevision:async(id:number,input:ArticleRevisionInput)=>{
        const response=await authorizedFetch(recommendationBase+'/'+id+'/article-revision',{method:'PUT',body:JSON.stringify(input)},{withJsonContentType:true});
        if(!response.ok)throw Object.assign(new Error(await parseErrorMessage(response)),{status:response.status});
        return parseSuccessPayload<ArticleRevisionReceipt>(response);
    },
    getIssueDate:(id:number,accessToken:string)=>requestRecommendationIssueDate(id,accessToken,'GET'),
    saveIssueDate:(id:number,input:Readonly<RecommendationIssueDateRequest>,accessToken:string)=>requestRecommendationIssueDate(id,accessToken,'PUT',input),
    getIssueDateSource:(id:number,sourceRef:string,accessToken:string)=>requestRecommendationIssueDate<RecommendationIssueDateSource>(id,accessToken,'GET',undefined,{sourceRef}),
    uploadIssueDateSource:(id:number,sourceRef:string,file:File,accessToken:string)=>requestRecommendationIssueDate<RecommendationIssueDateSource>(id,accessToken,'POST',undefined,{sourceRef,file}),
    createService:(offer:ServiceOffer)=>postJson<RecommendationDetail,ServiceOffer>(recommendationBase+'/service-offers',offer),
    saveService:(id:number,offer:ServiceOffer,version:number)=>putJson<RecommendationDetail,object>(recommendationBase+'/'+id+'/service-offer',{offer,version}),
    articleLanguage:(id:number,input:{locale:string;title:string;body:string;sourceHash:string;version:number;reviewed:boolean})=>putJson<RecommendationDetail,object>(recommendationBase+'/'+id+'/article-localizations',input),
    articleHistory:(id:number)=>storeGet<{id:number;recordedAt:string;facts:{title:string;body:string;sourceLocale:string|null;translations:Record<string,ArticleText>}}[]>(recommendationBase+'/'+id+'/article-history'),
    referenceHistory:(post:number,item:number)=>storeGet<{id:number;recordedAt:string;facts:Record<string,unknown>}[]>(recommendationBase+'/'+post+'/items/'+item+'/reference-history'),
    fromProduct:(id:number,input:{productId:string;productVersion:number;facts:RecommendationFacts;version:number;reviewed:boolean})=>recommendationMutation<RecommendationDetail>(recommendationBase+'/'+id+'/from-product',input),
    publishItem:(postId:number,itemId:number,input:RecommendationPublicationInput)=>recommendationMutation<RecommendationDetail>(recommendationBase+'/'+postId+'/items/'+itemId+'/publish',input),
    scanProduct:async(file:File)=>{const form=new FormData();form.set('file',file);const response=await authorizedFetch('/api/ai/recommendation-products/scan',{method:'POST',body:form});if(!response.ok)throw new Error(await parseErrorMessage(response));return parseSuccessPayload<{name:string;itemNumber:string;specification:string;brand:string;evidence:string;uncertain:boolean}>(response);},
    researchProduct:(itemNumber:string,productUrl?:string)=>postJson<{itemNumber:string;name:string;description:string;productUrl:string;images:string[]}[],object>('/api/ai/recommendation-products/research',{itemNumber,productUrl}),
    intake:async(id:number,input:{requestId:string;facts:RecommendationFacts;specification:string;brand:string;reviewed:boolean;displayUploadedImage:boolean;version:number;officialProductUrl?:string;officialImages:string[];existingProductId?:string;existingProductVersion?:number},file?:File)=>{const form=new FormData();form.set('input',new Blob([JSON.stringify(input)],{type:'application/json'}));if(file)form.set('file',file);const response=await authorizedFetch(recommendationBase+'/'+id+'/product-intake',{method:'POST',body:form});if(!response.ok)throw new Error(await parseErrorMessage(response));return parseSuccessPayload<{productId:string;productVersion:number;created:boolean;detail:RecommendationDetail}>(response);},
    galleryOrder:(post:number,item:number,orderedIds:string[],version:number)=>putJson<RecommendationDetail,object>(recommendationBase+'/'+post+'/items/'+item+'/gallery',{orderedIds,version}),
    galleryUpload:async(post:number,item:number,file:File,input:{version:number;sourceUrl:string;assetKey:string;label:string;itemNumber?:string|null;verified:boolean})=>{
        const form=new FormData();form.set('file',file);Object.entries(input).forEach(([key,value])=>{if(value!=null)form.set(key,String(value));});
        const response=await authorizedFetch(recommendationBase+'/'+post+'/items/'+item+'/gallery',{method:'POST',body:form});
        if(!response.ok)throw new Error(await parseErrorMessage(response));return parseSuccessPayload<RecommendationDetail>(response);
    },
    sales:(id:number,input:{reviews:SaleReview[];version:number;confirmedPreorder:boolean})=>putJson<RecommendationDetail,object>(recommendationBase+'/'+id+'/sales',input),
    localize:(id:number,input:{rows:LocalizationRow[];version:number;reviewed:boolean})=>putJson<RecommendationDetail,object>(recommendationBase+'/'+id+'/localizations',input),
    catalog:(id:number,input:{itemIds:number[];productId?:string;version:number})=>putJson<RecommendationDetail,object>(recommendationBase+'/'+id+'/catalog',input),
    list: (page: number) => storeGet<RecommendationSummary[]>(recommendationBase + '?page=' + page),
    nodes: () => storeGet<{id:number;name:string}[]>('/api/storefront/recommendation-nodes'),
    feed: (page: number, merchantId?:number) => storeGet<RecommendationDetail[]>('/api/storefront/recommendations?page=' + page + (merchantId ? '&merchantId='+merchantId : '')),
    get: (id: number, publicView = false, merchantId?:number) => storeGet<RecommendationDetail>((publicView ? '/api/storefront/recommendations/' : recommendationBase + '/') + id + (publicView && merchantId ? '?merchantId='+merchantId : '')),
    create: () => postJson<RecommendationDetail, object>(recommendationBase, {}),
    save: (id: number, title: string, body: string, version: number) => putJson<RecommendationDetail, object>(recommendationBase + '/' + id, { title, body, version }),
    publish: (id: number, version: number, publish: boolean) => postJson<RecommendationDetail, object>(recommendationBase + '/' + id + (publish ? '/publish' : '/withdraw'), { version }),
    editItem: (id: number, itemId: number, facts: RecommendationFacts, version: number) => {const {referencePrice:_price,originalPrice:_original,discountAmount:_discount,priceUnit:_unit,offerStart:_start,offerEnd:_end,priceChange:_change,referenceQuote:_quote,...metadata}=facts;return putJson<RecommendationDetail, object>(recommendationBase + '/' + id + '/items/' + itemId, { facts:metadata, version });},
    sourceImage: (id: number, imageUrl: string, facts: RecommendationFacts, version: number) => postJson<{detail: RecommendationDetail; productCreated: boolean; imageReused: boolean; priceUpdated: boolean}, object>(recommendationBase + '/' + id + '/source-image', {imageUrl,facts,version}),
    upload: async (id: number, file: File, name: string, itemNumber: string, referencePrice: number | null, version: number, facts?: RecommendationFacts) => {
        const body = new FormData();
        body.append('file', file);
        for (const [key,value] of Object.entries(facts ?? {name,itemNumber,referencePrice})) if (key==='referenceContext'&&value&&typeof value==='object'){for(const [field,entry] of Object.entries(value))if(entry!=null)body.append('referenceContext.'+field,String(entry));}else if(key!=='referenceQuote'&&value!=null&&value!=='')body.append(key,String(value));
        body.append('version', String(version));
        const response = await authorizedFetch(recommendationBase + '/' + id + '/images', { method: 'POST', body });
        if (!response.ok) throw new Error(await parseErrorMessage(response));
        return parseSuccessPayload<{ detail: RecommendationDetail; productCreated: boolean; imageReused: boolean; priceUpdated: boolean }>(response);
    },
    remove: async (id: number, itemId: number, version: number) => {
        const response = await authorizedFetch(recommendationBase + '/' + id + '/items/' + itemId + '?version=' + version, { method: 'DELETE' });
        if (!response.ok) throw new Error(await parseErrorMessage(response));
        return parseSuccessPayload<RecommendationDetail>(response);
    }
};

export type CartAvailabilityPreview = {
    count: number;
    items: {id: string; name: Record<string, string>; itemNumber: string | null}[];
    revision: string;
};

export type MerchantArchiveRow = {
    id: string;
    cartEnabled?: boolean;
    name: string;
    itemNumber?: string | null;
    brand?: string | null;
    specification?: string | null;
    categoryId?: string | null;
    categoryPath?: string | null;
    image?: string | null;
    mediaCount: number;
    netContent?: string;
    packSize?: string;
    catalogDriven: boolean;
    privateDraft: boolean;
    currentRegular?: Pick<ProductSale,'amount'|'currency'|'unit'> | null;
    rating?: number | null;
};
export type MerchantArchivePage = {rows: MerchantArchiveRow[]; total: number; allCartEnabled?: boolean};
export const merchantArchivePageSize = 24;

async function customerSsoWrite<T>(action: 'session' | 'link', body: object): Promise<T> {
    const url = '/api/auth/customer-sso/' + action;
    const linking = action === 'link';
    const response = await authorizedFetch(url, {method: 'POST', body: JSON.stringify(body)}, {
        withJsonContentType: true, includeAccessToken: linking, includeCsrfToken: linking,
        // Session exchange stays anonymous. Linking can outlive the access token while a provider
        // popup is open, so refresh the Bobuy session once and retry that authenticated write.
        retryOnUnauthorized: linking,
    });
    if (!response.ok) throw new Error(await parseErrorMessage(response, url));
    return parseSuccessPayload(response);
}

export type CustomerSsoConfig = {
    googleEnabled: boolean;
    appleEnabled: boolean;
    projectId?: string;
    authDomain?: string;
    appId?: string;
    apiKey?: string;
};

export const api = {
    merchantArchive: (page: number, query: string, signal?: AbortSignal) =>
        storeGet<MerchantArchivePage>('/api/merchant/product-archive?' + new URLSearchParams({page:String(page), query}), signal),
    merchantArchiveExport: () =>
        storeGet<{ids:string[];limitExceeded:boolean}>('/api/merchant/product-archive/export-selection'),
    costcoOnboarding:{
        status:()=>fetchJson<{workerEnabled:boolean;photoConfigurationIssue?:string|null}>('/api/ai/costco-onboarding/status',{workerEnabled:false}),
        number:(input:{requestId:string;supplierId:string;market:string;itemNumber:string})=>postJson<CostcoOnboardingJobView,typeof input>('/api/ai/costco-onboarding',input),
        photo:async(input:{requestId:string;supplierId:string;market:string},file:File)=>{
            const body=new FormData();body.set('requestId',input.requestId);body.set('supplierId',input.supplierId);body.set('market',input.market);body.set('file',file);
            const response=await authorizedFetch('/api/ai/costco-onboarding/photo',{method:'POST',body});if(!response.ok)throw new Error(await parseErrorMessage(response));return parseSuccessPayload<CostcoOnboardingJobView>(response);
        },
        list:()=>fetchJson<CostcoOnboardingJobView[]>('/api/ai/costco-onboarding?numbersOnly=true',[]),
        get:(id:string)=>fetchJson<CostcoOnboardingJobView>('/api/ai/costco-onboarding/'+encodeURIComponent(id),null as unknown as CostcoOnboardingJobView)
    },
    auth: {
        customerSsoConfig: async () => {
            const response = await fetch('/api/auth/customer-sso/config', {credentials: 'same-origin', cache: 'no-store'});
            return response.ok ? parseSuccessPayload<CustomerSsoConfig>(response) : null;
        },
        customerSsoSession: (body: {provider: string; idToken: string}) =>
            customerSsoWrite<AuthSessionResponse>('session', body),
        linkCustomerSso: (body: {provider: string; idToken: string} &
            ({password: string} | {currentProvider: string; currentIdToken: string})) =>
            customerSsoWrite<boolean>('link', body),
        register: (payload: { username: string; password: string; email: string }) =>
            postJson<AuthSessionResponse | {pendingReview:true}, typeof payload>('/api/auth/register', payload, { includeAccessToken: false, retryOnUnauthorized: false }),
        login: (payload: { username: string; password: string }) =>
            postJson<AuthSessionResponse, { username: string; password: string }>('/api/auth/login', payload, {
                includeAccessToken: false,
                retryOnUnauthorized: false
            }),
        refresh: () => refreshAuthSession(),
        logout: () =>
            postJson<{ revoked: boolean }, Record<string, never>>('/api/auth/logout', {}, {
                includeAccessToken: false,
                includeCsrfToken: true,
                retryOnUnauthorized: false
            }),
        me: () =>
            fetchJson<AuthenticatedUser>('/api/auth/me', {
                id: 0,
                username: '',
                name: '',
                roles: ['CUSTOMER']
            })
    },
    metrics: () => fetchJson<Metrics>('/api/metrics', fallback.metrics),
    deletedTrips: () => storeGet<Trip[]>('/api/trips/deleted'),
    deleteTrip: async (id: number) => {
        const response = await authorizedFetch(`/api/trips/${id}`, {method:'DELETE'});
        if (!response.ok) throw new Error(await parseErrorMessage(response));
    },
    restoreTrip: (id: number) => postJson<void, object>(`/api/trips/${id}/restore`, {}, {notifyOnError:false}),
    trips: () => fetchJson<Trip[]>('/api/trips', fallback.trips),
    orders: (tripId?: number) =>
        fetchJson<Order[]>(
            typeof tripId === 'number' ? `/api/orders?tripId=${tripId}` : '/api/orders',
            fallback.orders
        ),
    unassignedOrders: () => fetchJson<Order[]>('/api/orders?unassigned=true', []),
    users: () => fetchJson<User[]>('/api/users', fallback.users),
    adminUsers: () => fetchJson<ManagedUser[]>('/api/admin/users', []),
    privateMedia: async (path:string) => {
        if(!/^\/api\/merchant\/media\/[a-zA-Z0-9-]+$/.test(path)) throw new Error('Invalid media path');
        const response=await authorizedFetch(path);
        if(!response.ok) throw new Error(genericErrorMessage());
        return response.blob();
    },
    mailSettings: () => fetchJson<MailSettingsView | null>('/api/admin/settings/mail', null),
    saveMailSettings: (settings:MailSettingsEdit) => putJson<MailSettingsView,MailSettingsEdit>('/api/admin/settings/mail',settings, {notifyOnError:false}),
    testMailSettings: (recipient:string) => postJson<string,{recipient:string}>('/api/admin/settings/mail/test',{recipient}, {notifyOnError:false}),
    aiSettings: () => fetchJson<AiSettingsView | null>('/api/admin/settings/ai', null),
    discoverAiModels: (endpoint:string,apiKey:string) => postJson<AiModels,{endpoint:string;apiKey:string}>('/api/admin/settings/ai/models',{endpoint,apiKey},{notifyOnError:false}),
    saveAiSettings: (settings:{revision:number;endpoint:string;model:string;apiKey:string}) => putJson<AiSettingsView,typeof settings>('/api/admin/settings/ai',settings,{notifyOnError:false}),
    restoreAiSettings: (revision:number) => postJson<AiSettingsView,{revision:number}>('/api/admin/settings/ai/restore',{revision},{notifyOnError:false}),
    customerTrips: () => fetchJson<Trip[]>('/api/customer/trips', []),
    customerOrders: (tripId?: number) => fetchJson<Order[]>(
        tripId === undefined ? '/api/customer/orders' : `/api/customer/orders?tripId=${tripId}`, []
    ),
    customerUnassignedOrders: () => fetchJson<Order[]>('/api/customer/orders?unassigned=true', []),
    customerAmendment: (orderId:number) => customerAmendmentRequest(orderId),
    amendOwnOrder: (orderId:number,input:CustomerAmendmentInput) => customerAmendmentRequest(orderId,input),
    updateOrder: (order:Order) => putJson<Order,Order & {expectedOrderRevision?:number}>(`/api/orders/${order.id}`,{...order,expectedOrderRevision:order.orderRevision}),
    customerViewLedger: (tripId: number) => fetchJson<CustomerBalanceLedgerEntry[]>(`/api/customer/procurement/${tripId}/ledger`, []),
    confirmOwnLedger: (tripId: number, businessId: string, action: 'RECEIPT' | 'BILLING') =>
        postJson<CustomerBalanceLedgerEntry, { action: 'RECEIPT' | 'BILLING' }>(`/api/customer/procurement/${tripId}/ledger/${encodeURIComponent(businessId)}/confirm`, { action }),
    registerAccount: (account: { username: string; password: string; email: string }) =>
        postJson<AuthSessionResponse | {pendingReview:true}, { account: typeof account }>('/api/auth/register-account', { account }, { includeAccessToken: false, retryOnUnauthorized: false }),
    createUser: (user: UserEdit) => postJson<ManagedUser, UserEdit>('/api/admin/users', user, {notifyOnError:false}),
    updateUser: (id: number, user: UserEdit) => putJson<ManagedUser, UserEdit>(`/api/admin/users/${id}`, user, {notifyOnError:false}),
    createTrip: (trip: Pick<Trip, 'deliveryArea' | 'deliveryDate' | 'executionDate'>) =>
        postJson<Trip, Pick<Trip, 'deliveryArea' | 'deliveryDate' | 'executionDate'>>('/api/trips', trip),
    updateTrip: (id: number, trip: Pick<Trip, 'deliveryArea' | 'deliveryDate' | 'executionDate'>) =>
        putJson<Trip, Pick<Trip, 'deliveryArea' | 'deliveryDate' | 'executionDate'>>(`/api/trips/${id}`, trip),
    createOrder: (order: Omit<Order, 'id' | 'statusUpdatedAt' | 'totalAmount'>) =>
        postJson<Order, Omit<Order, 'id' | 'statusUpdatedAt' | 'totalAmount'>>('/api/orders', order),
    parseOrderText: (text: string) =>
        postJson<AiParseResponse, { text: string }>('/api/ai/parse', { text }),
    confirmAiMapping: (originalName: string, matchedName: string) =>
        postJson<void, { originalName: string; matchedName: string }>('/api/ai/experience/confirm', {
            originalName,
            matchedName
        }),
    updateOrderStatus: (orderId: number, status: string) =>
        patchJson<Order, { status: string }>(`/api/orders/${orderId}/status`, { status }),
    bulkUpdateTripOrderStatus: (tripId: number, targetStatus: string) =>
        patchJson<Order[], { targetStatus: string }>(`/api/trips/${tripId}/orders/bulk-status`, { targetStatus }),
    stockCategories: () => fetchJson<MobileCategory[]>('/api/mobile/categories', fallback.stockCategories),
    suppliers: () => fetchJson<MobileSupplier[]>('/api/mobile/suppliers', []),
    createSupplier: (supplier: MobileSupplier) =>
        postJson<MobileSupplier, MobileSupplier>('/api/mobile/suppliers', supplier),
    updateSupplier: (id: string, supplier: MobileSupplier) =>
        putJson<MobileSupplier, MobileSupplier>(`/api/mobile/suppliers/${id}`, supplier),
    translate: (text: string, targetLocale: string) =>
        postJson<AiTranslateResponse, { text: string; targetLocale: string }>('/api/ai/translate', {
            text,
            targetLocale
        }),
    recommendationWriting: (input:{step:'intent'|'prompt'|'draft';idea:string;brief:string;prompt:string;briefConfirmed:boolean;promptConfirmed:boolean;facts:string[]}) =>
        postJson<{step:string;text:string;provider:string;model:string},object>('/api/ai/recommendation-writing',input),
    onboardScan: (base64Image: string, sampleId?: string) =>
        postJson<AiOnboardingSuggestion, { base64Image: string; sampleId?: string }>('/api/ai/onboard/scan', { base64Image, sampleId }),
    onboardConfirm: (suggestion: AiOnboardingSuggestion) =>
        postJson<MobileProductResponse, AiOnboardingSuggestion>('/api/ai/onboard/confirm', {
            ...suggestion,
            mediaGallery: suggestion.mediaGallery?.map(media => ({...media, type: media.type?.toUpperCase()}))
        }),
    productBasisOptions:()=>storeGet<Record<string,number>>('/api/mobile/products/pricing-options'),
    product: (id:string) => storeGet<MobileProductResponse>('/api/mobile/products/'+encodeURIComponent(id)),
    products: () => fetchJson<MobileProductResponse[]>('/api/mobile/products', fallback.products),
    createProduct: (input: ProductPatch & {requestId:string;specification?:Record<string,string>;categoryNodeId?:string|null}) =>
        postJson<MobileProductResponse,object>('/api/mobile/products',input),
    patchProduct: (id: string, patch: ProductPatch) =>
        patchJson<MobileProductResponse, ProductPatch>(`/api/mobile/products/${encodeURIComponent(id)}`, patch,
            {notifyOnError: patch.cartEnabled === undefined}),
    previewCartAvailability: () =>
        storeGet<CartAvailabilityPreview>('/api/merchant/product-cart-availability/preview'),
    enableCartAvailability: (revision: string) =>
        postJson<{enabledIds: string[]}, {revision: string}>(
            '/api/merchant/product-cart-availability/enable', {revision}, {notifyOnError: false}),
    procurementHud: (tripId: number) =>
        fetchJson<ProcurementHudStats>(`/api/procurement/${tripId}/hud`, {
            tripId,
            totalEstimatedProfit: 0,
            currentPurchasedAmount: 0,
            currentFxRate: 1,
            referenceFxRate: 1,
            totalTripExpenses: 0,
            currentWeight: 0,
            currentVolume: 0,
            categoryCompletionPercent: {},
            partnerShares: []
        }),
    procurementExpenses: (tripId: number) => fetchJson<TripExpense[]>(`/api/procurement/${tripId}/expenses`, []),
    createProcurementExpense: (
        tripId: number,
        payload: { cost: number; category: string; receiptImageBase64?: string }
    ) =>
        postJson<TripExpense, { cost: number; category: string; receiptImageBase64?: string }>(
            `/api/procurement/${tripId}/expenses`,
            payload
        ),
    expenseReceiptPreview: (tripId: number, expenseId: number) =>
        fetchJson<{ expenseId: number; previewUrl: string }>(
            `/api/procurement/${tripId}/expenses/${expenseId}/receipt-preview`,
            { expenseId, previewUrl: '' }
        ),
    procurementProfitSharing: (tripId: number) =>
        fetchJson<ProfitSharingConfig>(`/api/procurement/${tripId}/profit-sharing`, {
            tripId,
            purchaserRatioPercent: 70,
            promoterRatioPercent: 30,
            shares: []
        }),
    updateProcurementProfitSharing: (
        tripId: number,
        payload: { purchaserRatioPercent: number; promoterRatioPercent: number }
    ) =>
        patchJson<ProfitSharingConfig, { purchaserRatioPercent: number; promoterRatioPercent: number }>(
            `/api/procurement/${tripId}/profit-sharing`,
            payload
        ),
    procurementLogistics: (tripId: number) =>
        fetchJson<LogisticsTracking[]>(`/api/procurement/${tripId}/logistics`, []),
    createProcurementLogistics: (
        tripId: number,
        payload: { trackingNumber: string; channel: string; provider: string }
    ) =>
        postJson<LogisticsTracking, { trackingNumber: string; channel: string; provider: string }>(
            `/api/procurement/${tripId}/logistics`,
            payload
        ),
    refreshProcurementLogistics: (tripId: number, trackingId: number) =>
        postJson<LogisticsTracking, Record<string, never>>(
            `/api/procurement/${tripId}/logistics/${trackingId}/refresh`,
            {}
        ),
    procurementAuditLogs: (tripId: number) =>
        fetchJson<FinancialAuditLog[]>(`/api/procurement/${tripId}/audit-logs`, []),
    customerBalanceLedger: (tripId: number) =>
        fetchJson<CustomerBalanceLedgerEntry[]>(`/api/procurement/${tripId}/ledger`, []),
    recordOfflinePayment: (
        tripId: number,
        payload: { businessId: string; amount: number; paymentMethod: string; note?: string }
    ) =>
        postJson<CustomerPaymentRecord, { businessId: string; amount: number; paymentMethod: string; note?: string }>(
            `/api/procurement/${tripId}/payments`,
            payload
        ),
    customerBalance: (customerId: number) =>
        fetchJson<CustomerBalanceSummary>(`/api/procurement/customers/${customerId}/balance`, {
            customerId,
            currentBalance: 0
        }),
    procurementPickingChecklist: (tripId: number) =>
        fetchJson<PickingChecklist[]>(`/api/procurement/${tripId}/picking`, []),
    updateProcurementPickingChecklist: (tripId: number, businessId: string, payload: { skuId: string; checked: boolean }) =>
        patchJson<PickingChecklist, { skuId: string; checked: boolean }>(
            `/api/procurement/${tripId}/picking/${encodeURIComponent(businessId)}`,
            payload
        ),
    procurementDeliveryPreparations: (tripId: number) =>
        fetchJson<DeliveryPreparation[]>(`/api/procurement/${tripId}/delivery-preparations`, []),
    exportDeliveryPreparations: async (tripId: number) => {
        const response = await authorizedFetch(`/api/procurement/${tripId}/delivery-preparations/export`);
        if (!response.ok) {
            const errorMessage = await parseErrorMessage(response);
            message.error(errorMessage);
            throw new Error(errorMessage);
        }
        return response.blob();
    },
    customerLedgerHistory: (customerId: number) =>
        fetchJson<CustomerPaymentRecord[]>(`/api/procurement/customers/${customerId}/ledger-history`, []),
    tripCustomerPayments: (tripId: number, businessId: string) =>
        fetchJson<CustomerPaymentRecord[]>(`/api/procurement/${tripId}/ledger/${encodeURIComponent(businessId)}/payments`, []),
    confirmCustomerLedger: (
        tripId: number,
        businessId: string,
        action: 'RECEIPT' | 'BILLING'
    ) =>
        postJson<CustomerBalanceLedgerEntry, { action: 'RECEIPT' | 'BILLING' }>(
            `/api/procurement/${tripId}/ledger/${encodeURIComponent(businessId)}/confirm`,
            { action }
        ),
    manualReconcile: (
        tripId: number,
        payload: { skuId: string; fromBusinessId: string; toBusinessId: string; quantity: number }
    ) =>
        postJson<ManualReconcileResponse, { skuId: string; fromBusinessId: string; toBusinessId: string; quantity: number }>(
            `/api/procurement/${tripId}/manual-reconcile`,
            payload
        ),
    exportProcurementSettlement: async (tripId: number, format: 'csv' | 'pdf') => {
        const response = await authorizedFetch(`/api/procurement/${tripId}/export?format=${format}`);
        if (!response.ok) {
            const errorMessage = await parseErrorMessage(response);
            message.error(errorMessage);
            throw new Error(errorMessage);
        }
        return response.blob();
    },
    exportCustomerStatement: async (tripId: number, businessId: string) => {
        const response = await authorizedFetch(`/api/procurement/${tripId}/customers/${encodeURIComponent(businessId)}/statement`);
        if (!response.ok) {
            const errorMessage = await parseErrorMessage(response);
            message.error(errorMessage);
            throw new Error(errorMessage);
        }
        return response.blob();
    },
    finalizeProcurementSettlement: (tripId: number) =>
        postJson<void, Record<string, never>>(`/api/procurement/${tripId}/finalize-settlement`, {}),
    procurementReceipts: (tripId: number) =>
        fetchJson<ProcurementReceipt[]>(`/api/procurement/${tripId}/receipts`, []),
    uploadProcurementReceipts: (
        tripId: number,
        payload: { receipts: Array<{ imageBase64: string; fileName?: string }> }
    ) =>
        postJson<ProcurementReceipt[], { receipts: Array<{ imageBase64: string; fileName?: string }> }>(
            `/api/procurement/${tripId}/receipts`,
            payload
        ),
    saveProcurementReceipt: (
        tripId: number,
        receiptId: number,
        payload: { processingStatus?: string; reconciliationResult: ProcurementReceipt['reconciliationResult'] }
    ) =>
        patchJson<ProcurementReceipt, { processingStatus?: string; reconciliationResult: ProcurementReceipt['reconciliationResult'] }>(
            `/api/procurement/${tripId}/receipts/${receiptId}`,
            payload
        ),
    rerecognizeProcurementReceipt: (tripId: number, receiptId: number) =>
        postJson<ProcurementReceipt, Record<string, never>>(
            `/api/procurement/${tripId}/receipts/${receiptId}/re-recognize`,
            {}
        ),
    getWallet: (partnerId: string) =>
        fetchJson<WalletSummary>(`/api/procurement/wallets/${partnerId}`, fallback.walletSummary),
    getWalletTransactions: (partnerId: string) =>
        fetchJson<WalletTransaction[]>(`/api/procurement/wallets/${partnerId}/transactions`, fallback.walletTransactions),
    quickOrder: (tripId: number, payload: { skuId: string; quantity: number; businessId: string }) =>
        postJson<Order, { skuId: string; quantity: number; businessId: string }>(`/api/orders/${tripId}/quick-order`, payload),
    getFinancialAuditLogs: (tripId: number) =>
        fetchJson<FinancialAuditLog[]>(`/api/financial/audit/${tripId}`, []),
    checkFinancialAuditIntegrity: (tripId: number) =>
        fetchJson<{ isValid: boolean }>(`/api/financial/audit/${tripId}/check-integrity`, { isValid: false }),
    procurementDeficitItems: (tripId: number) =>
        fetchJson<ProcurementDeficitItemResponse[]>(`/api/procurement/${tripId}/deficit`, []),
    procurementList: (tripId: number) =>
        fetchJson<ProcurementItemResponse[]>(`/api/trips/${tripId}/procurement-list`, []),
    sendChatMessage: (message: ChatMessage) =>
        postJson<ChatMessage, ChatMessage>('/api/chat/send', message),
    getOrderChatCursor: (orderId: number, params?: { beforeId?: number; limit?: number }) =>
        fetchJson<ChatConversationSlice>(
            `/api/chat/orders/${orderId}/cursor${buildChatCursorQuery(params)}`,
            { messages: [], nextCursor: null, hasMore: false }
        ),
    getOrderChat: (orderId: number) =>
        fetchJson<ChatMessage[]>(`/api/chat/orders/${orderId}`, []),
    getTripChatCursor: (tripId: number, params?: { beforeId?: number; limit?: number }) =>
        fetchJson<ChatConversationSlice>(
            `/api/chat/trips/${tripId}/cursor${buildChatCursorQuery(params)}`,
            { messages: [], nextCursor: null, hasMore: false }
        ),
    getTripChat: (tripId: number) =>
        fetchJson<ChatMessage[]>(`/api/chat/trips/${tripId}`, []),
    getPrivateChatCursor: (userA: string, userB: string, params?: { beforeId?: number; limit?: number }) =>
        fetchJson<ChatConversationSlice>(
            `/api/chat/private/cursor?userA=${encodeURIComponent(userA)}&userB=${encodeURIComponent(userB)}${buildChatCursorQuery(params, true)}`,
            { messages: [], nextCursor: null, hasMore: false }
        ),
    getPrivateChat: (userA: string, userB: string) =>
        fetchJson<ChatMessage[]>(`/api/chat/private?userA=${userA}&userB=${userB}`, []),
    deleteProduct: (id: string) =>
        authorizedFetch(`/api/mobile/products/${id}`, {
            method: 'DELETE'
        }).then(res => {
            if (!res.ok) throw new Error('Delete failed');
        })
};

export type StoreTrip = { id: number; merchantId: number; merchantName: string; deliveryArea: string; deliveryDate: string };
export type LiveCartCandidate = {productId:string;name:Record<string,string>;itemNumber?:string|null};
export type LiveCartLine = {id:number;productId:string|null;quantity:number;unitPrice:number|null;currency:string;ready:boolean;settlementId:number|null;version:number;productName:Record<string,string>;itemNumber?:string|null;productSpecification?:Record<string,string>;originalRequest?:string|null;originalSubmission?:string|null;requestedName?:string|null;requestedUnit?:string|null;requestConstraints?:string|null;quantityConfirmed?:boolean;requestBatchId?:string|null;temporary?:boolean;dismissed?:boolean;candidates?:LiveCartCandidate[]};
export type LiveCart = {id:number;customerId?:number;merchantId:number;version:number;customerName?:string;emailVerified?:boolean;openLines:LiveCartLine[];openTotal:{amount:number;unpricedLineCount:number;itemCount?:number}};
export type TextPurchaseResult = {batchId:string;cart:LiveCart;replayed:boolean;alreadyPresent:{lineId:number;name:Record<string,string>;requestedName:string;quantity:number}[]};
async function cartJson<T>(path:string, method:string, body?:unknown):Promise<T>{const response=await authorizedFetch(path,{method,headers:body?{'Content-Type':'application/json'}:undefined,body:body?JSON.stringify(body):undefined});if(!response.ok)throw new Error(await parseErrorMessage(response));return response.json() as Promise<T>;}
export const liveCartApi = {
 customer:()=>cartJson<LiveCart[]>('/api/cart','GET'),
 add:(productId:string,expectedVersion:number,quantity=1)=>cartJson<LiveCart>('/api/cart/lines','POST',{productId,quantity,expectedVersion}),
 remove:(cart:number,line:number,version:number)=>cartJson<LiveCart>(`/api/cart/${cart}/lines/${line}?expectedVersion=${version}`,'DELETE'),
 importDraft:(input:{merchantId:number;expectedVersion:number;items:Record<string,number>;sourceTripId:number;targetTripId:number})=>cartJson<LiveCart>('/api/cart/import-draft','POST',input),
 addText:(input:{operationId:string;merchantId:number;expectedVersion:number;text:string;recognize:boolean})=>cartJson<TextPurchaseResult>('/api/cart/text-requests','POST',input),
 change:(cart:number,line:number,quantity:number,version:number)=>cartJson<LiveCart>(`/api/cart/${cart}/lines/${line}`,'PATCH',{quantity,expectedVersion:version}),
 link:(cart:number,line:number,productId:string,version:number)=>cartJson<LiveCart>(`/api/cart/${cart}/lines/${line}/link`,'POST',{productId,expectedVersion:version}),
 unlink:(cart:number,line:number,version:number)=>cartJson<LiveCart>(`/api/cart/${cart}/lines/${line}/link?expectedVersion=${version}`,'DELETE'),
 undo:(batch:string,version:number)=>cartJson<LiveCart>(`/api/cart/text-requests/${batch}?expectedVersion=${version}`,'DELETE'),
 merchantChanges:(since=0)=>cartJson<{changes:LiveCart[];version:number}>(`/api/merchant/live-carts?status=OPEN&since=${since}`,'GET'),
 merchantAdd:(cart:number,input:{operationId:string;expectedVersion:number;text:string;recognize:boolean})=>cartJson<TextPurchaseResult>(`/api/merchant/live-carts/${cart}/text-requests`,'POST',input),
 merchantAddForTarget:(input:{operationId:string;text:string;recognize:boolean}&({orderId:number;expectedVersion?:number;customerId?:never}|{customerId:number;expectedVersion:number;orderId?:never}))=>cartJson<TextPurchaseResult>('/api/merchant/live-carts/text-requests','POST',input),
 merchantLink:(cart:number,line:number,productId:string,version:number)=>cartJson<LiveCart>(`/api/merchant/live-carts/${cart}/lines/${line}/link`,'POST',{productId,expectedVersion:version}),
 merchantTemporary:(cart:number,line:number,version:number)=>cartJson<LiveCart>(`/api/merchant/live-carts/${cart}/lines/${line}/temporary`,'POST',{expectedVersion:version}),
 merchantDismiss:(cart:number,line:number,version:number)=>cartJson<LiveCart>(`/api/merchant/live-carts/${cart}/lines/${line}/dismiss`,'POST',{expectedVersion:version})
};
export type StoreProduct = { id: string; merchantId: number; name: Record<string, string>; description: Record<string, string>; brand: string; price: number; categoryId: string; images: string[]; cartEnabled?:boolean;recommendationReady?:boolean;currency?:string;saleUnit?:string;priceRevision?:number;priceToken?:string;regularPrice?:number;priceAdjustmentId?:number;priceValidFrom?:string;priceValidUntil?:string;priceChange?:PriceChangeView|null };
export type PublicReferencePrice={documentId:number;documentNumber:string;channel:string;currency:string;unit:string;amount:number;regularAmount:number|null;promotion:boolean;startsAt:string;endsAt:string|null;type:PriceChangeView['type'];state:string};
export type PublicCatalogEntry = {cartEnabled?:boolean;rating?:number|null;introduction?:Record<string,string>;referencePrices?:PublicReferencePrice[];
    productId:string; merchantId:number; name:Record<string,string>; description:Record<string,string>;
    brand:string|null; itemNumber:string|null; specification:Record<string,string>; model:string|null; packaging:string|null;
    gallery:RecommendationPicture[]; categories:RecommendationLabel[];
    referenceOffers:{postId:number;facts:RecommendationItem}[]; reviewedMaster:boolean;
    /** Optional public projection marker for a newly quick-published product awaiting its first approved image. */
    rapidListingImagePending?:boolean;
};
export type PublicCatalogPage = {items:PublicCatalogEntry[];page:number;size:number;total:number;hasNext:boolean};
export type MerchantCustomer = { customerId: number; name: string; emailVerified: boolean; merchantApproved: boolean; approvedAt?: string };
async function storeGet<T>(path: string, signal?: AbortSignal): Promise<T> {
    const publicRead=path.startsWith('/api/storefront/');
    const response = publicRead
        ? await retryRead(signal => authorizedFetch(path, { cache: 'no-store', signal }, { includeAccessToken: false, retryOnUnauthorized: false }))
        : await authorizedFetch(path, signal ? {signal} : undefined);
    if (response.status===409) {const body=await response.clone().json().catch(()=>({}));if(body.errorCode==='BROWSE_CHANGED')throw new Error('browse.changed');}
    if(response.status===400&&/\/api\/storefront\/(product-browse|recommendation-browse|product-sales)/.test(path))throw new Error('browse.invalid');
    if (!response.ok) throw new ReadRequestError(await parseErrorMessage(response), publicRead && isTransientReadStatus(response.status));
    return parseSuccessPayload<T>(response);
}
export type ProductMarkerColor = 'red'|'orange'|'gold'|'green'|'blue'|'purple'|'gray';
export type ProductMarkerInput = {code:string;badge:string;name:Record<string,string>;description:Record<string,string>;color:ProductMarkerColor;sortOrder:number;enabled:boolean};
export type ProductMarkerDefinition = ProductMarkerInput & {id:string;version:number};
export type ProductMarkerAssignment = {productId:string;markerIds:string[];version:number};
export type PublicMarkerAssignment = {productId:string;markers:ProductMarkerDefinition[]};
export const productMarkerApi = {
    list:()=>storeGet<ProductMarkerDefinition[]>('/api/merchant/product-markers'),
    create:(input:ProductMarkerInput)=>postJson<ProductMarkerDefinition,ProductMarkerInput>('/api/merchant/product-markers',input),
    update:(id:string,input:ProductMarkerInput & {version:number})=>putJson<ProductMarkerDefinition,typeof input>('/api/merchant/product-markers/'+encodeURIComponent(id),input),
    defaults:()=>postJson<ProductMarkerDefinition[],object>('/api/merchant/product-markers/defaults',{}),
    assignment:(id:string)=>storeGet<ProductMarkerAssignment>('/api/merchant/product-markers/products/'+encodeURIComponent(id)),
    assign:(id:string,input:{markerIds:string[];version:number})=>putJson<ProductMarkerAssignment,typeof input>('/api/merchant/product-markers/products/'+encodeURIComponent(id),input),
    publicAssignments:(ids:string[])=>storeGet<PublicMarkerAssignment[]>('/api/storefront/product-marker-assignments?'+new URLSearchParams({productIds:ids.join(',')})),
    markedCatalog:(page=0,merchantId?:number)=>storeGet<PublicCatalogPage>('/api/storefront/marked-product-catalog?'+new URLSearchParams({page:String(page),...(merchantId===undefined?{}:{merchantId:String(merchantId)})}))
};
export type SavedDeliveryAddress = {id: string; primary: boolean; address: SelfAddress};
const addressBookPath = '/api/auth/profile/addresses';
export const addressBookApi = {
    list: () => apiRequest<SavedDeliveryAddress[]>(addressBookPath),
    save: (id: string | undefined, address: SelfAddress) => apiRequest<SavedDeliveryAddress[]>(
        id ? addressBookPath + '/' + id : addressBookPath, id ? 'PATCH' : 'POST', address),
    makePrimary: (id: string) => apiRequest<SavedDeliveryAddress[]>(addressBookPath + '/' + id + '/primary', 'PUT'),
    remove: (id: string, replacement?: string) => apiRequest<SavedDeliveryAddress[]>(
        addressBookPath + '/' + id + (replacement ? '?' + new URLSearchParams({replacement}) : ''), 'DELETE'),
};
export const storefrontApi = {
    profile: () => storeGet<SelfProfile>('/api/auth/profile'),
    saveProfile: (payload: SelfProfilePatch) => patchJson<SelfProfile, SelfProfilePatch>('/api/auth/profile', payload),
    categoryIcons:()=>storeGet<string[]>('/api/storefront/category-icons'),
    productOverview:(query:BrowseQuery)=>storeGet<BrowsePage<ProductBrowseCard>>('/api/storefront/product-browse/overview?'+browseQuery(query)),
    productShelf:(query:BrowseQuery)=>storeGet<BrowsePage<ProductBrowseCard>>('/api/storefront/product-browse/shelf?'+browseQuery(query)),
    productBrowse:(query:BrowseQuery)=>storeGet<BrowsePage<ProductBrowseCard>>('/api/storefront/product-browse?'+browseQuery(query)),
    productDetail:(id:string,merchantId?:number)=>storeGet<{item:PublicCatalogEntry;markers:ProductMarkerDefinition[];revision:string}>('/api/storefront/product-browse/'+encodeURIComponent(id)+'?'+browseQuery({merchantId})),
    productSales:(ids:string[])=>{if(!ids.length||ids.length>24||new Set(ids).size!==ids.length)return Promise.reject(new Error('browse.invalid'));return storeGet<StoreProduct[]>('/api/storefront/product-sales?'+new URLSearchParams({productIds:ids.join(',')}));},
    browseItems:(query:BrowseQuery)=>storeGet<BrowsePage<RecommendationOccurrence>>('/api/storefront/recommendation-browse/items?'+browseQuery(query)),
    browseIssues:(query:BrowseQuery)=>storeGet<IssueDirectoryPage>('/api/storefront/recommendation-browse/issues?'+browseQuery(query)),
    productCatalog: (page=0,merchantId?:number) => storeGet<PublicCatalogPage>('/api/storefront/product-catalog?'+new URLSearchParams({page:String(page),...(merchantId===undefined?{}:{merchantId:String(merchantId)})})),
    trips: () => storeGet<StoreTrip[]>('/api/storefront/trips'),
    activeTrips: () => storeGet<StoreTrip[]>('/api/storefront/trips?includeCurrent=true'),
    products: () => storeGet<StoreProduct[]>('/api/storefront/products'),
    customers: () => storeGet<MerchantCustomer[]>('/api/merchant/customers'),
    approve: (id: number) => postJson<boolean, object>(`/api/merchant/customers/${id}/approve`, {}),
    resend: () => postJson<boolean, object>('/api/auth/email/resend', {}),
    verify: (code: string) => postJson<boolean, object>('/api/auth/email/verify', { code }),
    checkout: (payload: { requestId: string; tripId: number; currency?:string; liveCart?:{id:number;version:number}; items: { productId: string; quantity: number;priceRevision?:number;currency?:string;priceToken?:string }[] }) =>
        postJson<{ orderId: number; total: number;currency:string; status: string; emailVerified: boolean; merchantApproved: boolean }, typeof payload>('/api/checkout', payload)
};

export type SelfAddress = {areaCode?:string|null;contactName?:string|null;phone?:string|null;countryRegion?:string|null;city?:string|null;addressLine?:string|null;postalCode?:string|null;latitude?:number|null;longitude?:number|null};
export type SelfSocialInput = {platform:string;handle:string;displayName?:string|null};
export type SelfProfile = {id:number;username:string;name:string;email:string;emailVerified:boolean;phone?:string|null;defaultAddress?:SelfAddress|null;socialAccounts:Array<SelfSocialInput & {verified:boolean}>};
export type SelfProfilePatch = {name?:string;email?:string;phone?:string|null;defaultAddress?:SelfAddress|null;socialAccounts?:SelfSocialInput[]};

export type BrowseQuery={offset?:number;limit?:number;sections?:boolean;scopeCategory?:string;sort?:string;page?:number;merchantId?:number;query?:string;category?:string;locale?:string;marked?:boolean;markedFirst?:boolean;revision?:string;issueId?:number;period?:'current'|'history'|'all'};
function browseQuery(query:BrowseQuery){return new URLSearchParams(Object.entries(query).filter(([,value])=>value!==undefined).map(([key,value])=>[key,String(value)]));}
export type BrowseFacet=RecommendationLabel&{count:number;parentId?:string|null;icon?:string|null;imageUrl?:string|null};
export type BrowsePage<T>={offset?:number|null;items:T[];page:number;size:number;scopeTotal:number;matchedTotal:number;hasNext:boolean;revision:string;datasetRevision:string;categories:BrowseFacet[];unclassified:number;shelves?:{category:string;items:T[];total:number}[];selectedCategory?:string;markedScopeTotal?:number;japanDay?:string;productOccurrences?:number;serviceCards?:number};
export type CardReference={priceChange?:PriceChangeView|null;originalPrice?:number|null;discountAmount?:number|null;amount:number;currency:string;unit?:string|null;postId:number;itemId:number;state:'ACTIVE'|'EXPIRED'|'FUTURE'|'UNKNOWN'};
export type ProductBrowseCard=Omit<PublicCatalogEntry,'gallery'|'description'|'referenceOffers'>&{image:RecommendationPicture|null;markers:ProductMarkerDefinition[];reference?:CardReference|null};
export type RecommendationBrowseItem=Omit<RecommendationItem,'imageUrl'|'gallery'|'description'|'sourceFacts'>&{image:RecommendationPicture|null;rating?:number|null};
export type ServiceBrowseCard=Pick<ServiceOffer,'provider'|'staff'|'hours'|'originalPrice'|'price'|'currency'|'taxIncluded'|'fees'|'noExtraFees'|'applicationStart'|'applicationEnd'|'serviceStart'|'serviceEnd'|'basis'|'packages'>;
export type RecommendationOccurrence={key:string;post:RecommendationSummary;title:string;history:boolean;item:RecommendationBrowseItem|null;service:boolean;serviceSummary:ServiceBrowseCard|null};
export type IssueDirectoryEntry={post:RecommendationSummary;title:string;history:boolean;itemCount:number;service:boolean;publicItemCount?:number;issueDate?:string|null;issueDateSource?:'REVIEWED_SOURCE'|'UNKNOWN';suppliers?:RecommendationLabel[]};
export type IssueDirectoryPage={items:IssueDirectoryEntry[];page:number;size:number;total:number;hasNext:boolean;revision:string;datasetRevision:string;japanDay:string};

function buildChatCursorQuery(params?: { beforeId?: number; limit?: number }, hasExistingQuery = false) {
    if (!params?.beforeId && !params?.limit) {
        return '';
    }
    const search = new URLSearchParams();
    if (params.beforeId) {
        search.set('beforeId', String(params.beforeId));
    }
    if (params.limit) {
        search.set('limit', String(params.limit));
    }
    return `${hasExistingQuery ? '&' : '?'}${search.toString()}`;
}

export type ProductRegionConfig = {supplierId: string | null; shippingOverride: string[] | null; tripIds: number[]; purchasePointAreas: string[]};
export type TripRegionConfig = {shelfAreas: string[]; destinationAreas: string[]};
const regionConfigPath = '/api/merchant/regional-shelves/';
export const regionalShelfApi = {
    product: (id: string) => storeGet<ProductRegionConfig>(regionConfigPath + 'products/' + encodeURIComponent(id)),
    saveProduct: (id: string, config: ProductRegionConfig) => putJson<ProductRegionConfig, ProductRegionConfig>(regionConfigPath + 'products/' + encodeURIComponent(id), config),
    supplier: (id: string) => storeGet<string[]>(regionConfigPath + 'suppliers/' + encodeURIComponent(id)),
    saveSupplier: (id: string, areas: string[]) => putJson<string[], string[]>(regionConfigPath + 'suppliers/' + encodeURIComponent(id), areas),
    trip: (id: number) => storeGet<TripRegionConfig>(regionConfigPath + 'trips/' + id),
    saveTrip: (id: number, config: TripRegionConfig) => putJson<TripRegionConfig, TripRegionConfig>(regionConfigPath + 'trips/' + id, config)
};

export type MerchantTripImpact = {
    tripId:number;status:string;reason?:string;cancelledAt?:string;cancelledBy?:number;
    orders:{id:number;businessId:string;status:string;held:boolean;cancellable:boolean;bound?:boolean;
      lines?:{id:number;name?:string;quantity:number;unitPrice:number}[]}[];
};
export type MerchantProfileFields = {
    alias: string;
    phone: string | null;
    addresses: string[];
    socials: {platform: string; handle: string}[];
};
export type MerchantProfile = MerchantProfileFields & {id: string; profileNumber: string; accountId?: number | null};
export type MerchantOrderDraft = {id:string;tripId:number;profileId?:string;accountId?:number;bookable:boolean;orderId?:number};
export const merchantWorkflows = {
    tripImpact:(id:number)=>storeGet<MerchantTripImpact>(`/api/merchant/trip-cancellations/${id}`),
    cancelTrip:(id:number,body:{reason:string;action?:'HOLD'|'CANCEL_ELIGIBLE'})=>
        postJson<MerchantTripImpact,typeof body>(`/api/merchant/trip-cancellations/${id}`,body),
    resolveOrder:(trip:number,order:number,targetTripId?:number)=>
        postJson<MerchantTripImpact,object>(`/api/merchant/trip-cancellations/${trip}/orders/${order}`,{targetTripId}),
    reassignOrder:(order:number,body:{targetTripId:number|null;confirmBound?:boolean;lines?:{lineId:number;quantity:number}[]})=>
        postJson<{orderId:number;newOrderId?:number;fromTripId:number;toTripId:number|null},typeof body>(`/api/merchant/orders/${order}/reassignment`,body),
    profiles:()=>storeGet<MerchantProfile[]>('/api/merchant/customer-profiles'),
    createProfile:(id:string,fields:MerchantProfileFields)=>postJson<MerchantProfile,object>('/api/merchant/customer-profiles',{id,...fields},{notifyOnError:false}),
    updateProfile:(id:string,fields:MerchantProfileFields,previous?:MerchantProfile)=>putJson<MerchantProfile,object>(`/api/merchant/customer-profiles/${id}`,{...fields,previous},{notifyOnError:false}),
    linkProfile:(id:string,accountId:number)=>postJson<MerchantProfile,object>(`/api/merchant/customer-profiles/${id}/link`,{accountId}),
    drafts:()=>storeGet<MerchantOrderDraft[]>('/api/merchant/order-drafts'),
    createDraft:(body:{id:string;tripId:number;profileId?:string;accountId?:number;newAlias?:string})=>
        saveOperation<MerchantOrderDraft>(body.id, 'save-draft', '/api/merchant/order-drafts', body, {
            request: (url, init) => authorizedFetch(url, init, {
                retryOnUnauthorized: false, withJsonContentType: init.method === 'POST'
            }),
            refresh: refreshAuthSession
        }, result => result.id === body.id && result.tripId === body.tripId),
    submitDraft:(id:string,body:{productId:string;quantity:number;unitPrice:number})=>
        postJson<Order,typeof body>(`/api/merchant/order-drafts/${id}/submit`,body)
};

export type TripEntry = {order: Order; profileId?: string | null; editable: boolean};
export type TripView = {
    orderMode?: 'LEGACY' | 'ACTIVE' | 'READ_ONLY';
    trip: Trip; bookable: boolean; members: string[]; entries: TripEntry[];
    accounts?: Record<number,string>;
    categories: Record<string,{id:string; name:Record<string,string>}>;
};
export type TripChoice = {
    id:string; name:Record<string,string>; number?:string; unit?:string; currency:string; price:number;
};
export function tripCustomers(id:number) {
    const path = `/api/merchant/trips/${id}/customers`;
    return {
        view: () => storeGet<TripView>(path),
        products: () => storeGet<TripChoice[]>(path+'/products'),
        join: (profile:string) => postJson<void,object>(path+'/join/'+profile,{}),
        create: (body:object) => postJson<void,object>(path+'/orders',body),
        change: ({order,profileId}:TripEntry, body:object) =>
            postJson<void,object>(path+'/orders/'+order.id,{...body,profileId,customerId:order.customerId,revision:order.orderRevision})
    };
}
