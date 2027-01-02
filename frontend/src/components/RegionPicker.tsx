import {Button, Cascader} from 'antd';
import {useEffect, useState} from 'react';
import {masterDataApi, type GeographicArea} from '../api';
import {useI18n} from '../i18n';

type Option = {value:string; label:string; isLeaf:boolean; children?:Option[]};
type Selection = {areaCode:string; country:string; locality?:string};

export default function RegionPicker({label, onPick, disabled, popupClassName}: {
    label:string; onPick:(selection:Selection)=>void; disabled?:boolean; popupClassName?:string;
}) {
    const {locale, t} = useI18n();
    const [selection, setSelection] = useState<Selection>();
    const [options, setOptions] = useState<Option[]>([]);
    const [failed, setFailed] = useState(false);
    const [retry, setRetry] = useState(0);
    function toOption(area: GeographicArea): Option {
        const label = area.level === 1 ? new Intl.DisplayNames([locale], {type:'region'}).of(area.code) ?? area.name : area.name;
        return {value:area.code, label, isLeaf:area.level === 3};
    }
    useEffect(() => {
        let active = true;
        setFailed(false);
        void masterDataApi.geographicAreas().then(rows => {
            if (active) setOptions(rows.map(toOption));
        }, () => { if (active) setFailed(true); });
        return () => { active = false; };
    }, [locale, retry]);

    async function loadData(selected: Option[]) {
        const node = selected[selected.length - 1];
        try {
            const children = await masterDataApi.geographicAreas(node.value);
            node.children = children.map(toOption);
            node.isLeaf = children.length === 0;
            setOptions(previous => [...previous]);
            setFailed(false);
        } catch {
            setFailed(true);
        }
    }

    return <div>
        <Cascader<Option> popupClassName={popupClassName}
            aria-label={label} placeholder={label} options={options}
            style={{width:'100%', minHeight:44}} disabled={disabled} changeOnSelect
            loadData={loadData} onChange={(_, selected) => {
                const last = selected?.[selected.length - 1];
                setSelection(last ? {areaCode:last.value, country:selected[0].label,
                    locality:selected.length === 3 ? last.label : undefined} : undefined);
            }}
        />
        {selection && <Button disabled={disabled} style={{minHeight:44}} onClick={() => onPick(selection)}>
            {t('region.select')}
        </Button>}
        {failed && <Button onClick={() => setRetry(n => n + 1)}>{t('maintenance.retry')}</Button>}
    </div>;
}
