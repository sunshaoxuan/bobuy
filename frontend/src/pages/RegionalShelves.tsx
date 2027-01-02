import './referencePages.css';
import {Alert, Button, Card, Empty, Select, Space, Switch} from 'antd';
import {useEffect, useState} from 'react';
import {api, regionalShelfApi, type ProductRegionConfig, type TripRegionConfig} from '../api';
import RegionPicker from '../components/RegionPicker';
import {localizedContent, useI18n} from '../i18n';

type Choice = {value:string; label:string};
type Catalog = {products:Choice[]; suppliers:Choice[]; trips:Choice[]};
type Config = {kind:'product'; value:ProductRegionConfig}
    | {kind:'supplier'; value:string[]}
    | {kind:'trip'; value:TripRegionConfig};
type Kind = Config['kind'];

function AreaList({label, values, onChange, disabled}: {
    label:string; values:string[]; onChange:(codes:string[])=>void; disabled:boolean;
}) {
    const {t} = useI18n();
    return <section className="shelf-areas" aria-label={label}>
        <p>{label}</p>
        <div className="area-values">{values.map(code =>
            <Button key={code} disabled={disabled} aria-label={t('reference.remove')+' '+code}
                onClick={() => onChange(values.filter(value => value !== code))}>{code} ×</Button>)}</div>
        <RegionPicker popupClassName="reference-options" label={label} disabled={disabled} onPick={({areaCode}) => {
            if (!values.includes(areaCode)) onChange([...values,areaCode]);
        }}/>
    </section>;
}

export default function RegionalShelves() {
    const {locale, t} = useI18n();
    const [catalog, setCatalog] = useState<Catalog>();
    const [kind, setKind] = useState<Kind>('product');
    const [id, setId] = useState<string>();
    const [config, setConfig] = useState<Config>();
    const [loading, setLoading] = useState(false);
    const [saving, setSaving] = useState(false);
    const [notice, setNotice] = useState<'saved'|'error'>();
    const [attempt, setAttempt] = useState(0);
    useEffect(() => {
        let active = true;
        void Promise.all([api.products(), api.suppliers(), api.trips()]).then(([products,suppliers,trips]) => {
            if (!active) return;
            setCatalog({
                products:products.map(({product}) => ({value:product.id,label:localizedContent(product.name,locale)||product.itemNumber||t('common.unknown')})),
                suppliers:suppliers.map(supplier => ({value:supplier.id,label:localizedContent(supplier.name,locale)||t('common.unknown')})),
                trips:trips.map(trip => ({value:String(trip.id),label:`${trip.deliveryDate} · ${trip.deliveryArea}`}))
            });
        }, () => { if (active) setNotice('error'); });
        return () => { active = false; };
    }, [locale,attempt]);
    useEffect(() => {
        if (!id) return;
        let active = true;
        setLoading(true);
        const pending: Promise<Config> = kind === 'product' ? regionalShelfApi.product(id).then(value => ({kind,value}))
            : kind === 'supplier' ? regionalShelfApi.supplier(id).then(value => ({kind,value}))
            : regionalShelfApi.trip(Number(id)).then(value => ({kind,value}));
        void pending.then(value => { if (active) setConfig(value); }, () => { if (active) setNotice('error'); })
            .finally(() => { if (active) setLoading(false); });
        return () => { active = false; };
    }, [id,kind,attempt]);

    async function save() {
        if (!config || !id || saving) return;
        setSaving(true);
        setNotice(undefined);
        try {
            if (config.kind === 'product') setConfig({kind:'product',value:await regionalShelfApi.saveProduct(id,config.value)});
            if (config.kind === 'supplier') setConfig({kind:'supplier',value:await regionalShelfApi.saveSupplier(id,config.value)});
            if (config.kind === 'trip') setConfig({kind:'trip',value:await regionalShelfApi.saveTrip(Number(id),config.value)});
            setNotice('saved');
        } catch {
            setNotice('error');
        } finally {
            setSaving(false);
        }
    }

    const choices = catalog?.[kind === 'product' ? 'products' : kind === 'supplier' ? 'suppliers' : 'trips'];
    const picker = (key:string, areas:string[], change:(values:string[])=>void) =>
        <AreaList label={t('region.' + key)} values={areas} onChange={change} disabled={saving}/>;
    const product = config?.kind === 'product' ? config.value : undefined;
    const trip = config?.kind === 'trip' ? config.value : undefined;
    return <div className="page-card reference-page shelf-reference">
        <h1>{t('region.title')}</h1>
        <Card className="shelf-config">
            <Space direction="vertical" size="middle" style={{width:'100%'}}>
                <div className="shelf-scope">
                <div><strong>{t('region.record_type')}</strong>
                <Select<Kind> popupClassName="reference-options" aria-label={t('region.record_type')} value={kind} disabled={saving}
                    style={{width:'100%', minHeight:44}}
                    options={(['product','supplier','trip'] as const).map(value => ({value,label:t('region.'+value)}))}
                    onChange={value => { setKind(value); setId(undefined); setConfig(undefined); setLoading(false); setNotice(undefined); }}/>
                </div>
                <div><strong>{t('region.'+kind)}</strong>
                {choices?.length === 0 ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} /> :
                <Select popupClassName="reference-options" aria-label={t('region.'+kind)} placeholder={t('region.'+kind)} value={id} disabled={saving || !catalog}
                    style={{width:'100%', minHeight:44}} showSearch optionFilterProp="label"
                    options={choices}
                    onChange={value => { setId(value); setConfig(undefined); setNotice(undefined); }}/>}
                </div></div>
                {notice === 'error' && <Alert type="error" message={t('errors.request_failed')}
                    action={<Button onClick={() => { setNotice(undefined); setAttempt(n => n + 1); }}>{t('maintenance.retry')}</Button>}/>}
                {notice === 'saved' && <Alert type="success" message={t('region.saved')}/>}
                {loading && <Alert type="info" message={t("products.archive_loading")}/>}
                {product && <>
                    <div><strong>{t('region.supplier')}</strong>
                    <Select popupClassName="reference-options" aria-label={t('region.supplier')} placeholder={t('region.supplier')} value={product.supplierId ?? undefined}
                        allowClear disabled={saving} options={catalog?.suppliers}
                        labelRender={({label}) => label ?? t('reference.unavailable')} style={{width:'100%', minHeight:44}}
                        onChange={value => setConfig({kind:'product',value:{...product,supplierId:value ?? null}})}/>
                    </div><div><strong>{t('region.bound_trips')}</strong>
                    <Select popupClassName="reference-options" mode="multiple" aria-label={t('region.bound_trips')} placeholder={t('region.bound_trips')}
                        labelRender={({label}) => label ?? t('reference.unavailable')}
                        value={product.tripIds.map(String)} options={catalog?.trips} disabled={saving}
                        style={{width:'100%', minHeight:44}} onChange={values =>
                            setConfig({kind:'product',value:{...product,tripIds:values.map(Number)}})}/>
                    </div>
                    {picker('purchase_points',product.purchasePointAreas,purchasePointAreas =>
                        setConfig({kind:'product',value:{...product,purchasePointAreas}}))}
                    <label className="shelf-toggle"><Switch aria-label={t('region.override')} checked={product.shippingOverride !== null} disabled={saving}
                        onChange={checked => setConfig({kind:'product',value:{...product,shippingOverride:checked ? [] : null}})}/> {t('region.override')}</label>
                    {product.shippingOverride !== null && <>
                        {picker('shipping_areas',product.shippingOverride,shippingOverride =>
                            setConfig({kind:'product',value:{...product,shippingOverride}}))}
                        {product.shippingOverride.length === 0 && <Alert type="info" message={t('region.empty_override')}/>}
                    </>}
                </>}
                {config?.kind === 'supplier' && picker('shipping_areas',config.value,value => setConfig({kind:'supplier',value}))}
                {trip && <>
                    {picker('shelf_areas',trip.shelfAreas,shelfAreas => setConfig({kind:'trip',value:{...trip,shelfAreas}}))}
                    {picker('delivery_areas',trip.destinationAreas,destinationAreas => setConfig({kind:'trip',value:{...trip,destinationAreas}}))}
                </>}
                {config && <Button type="primary" loading={saving} onClick={() => void save()} style={{minHeight:44}}>
                    {t('region.save')}
                </Button>}
            </Space>
        </Card>
    </div>;
}
