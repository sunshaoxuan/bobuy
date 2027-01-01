import {Alert} from 'antd';
import {useEffect, useState} from 'react';
import {authorizedFetch} from '../api';
import {useI18n} from '../i18n';
import {currentOwner, maintenanceEvent, operationEvent, type OperationNotice} from '../merchantOperation';

export default function MerchantOperationNotice() {
    const {locale, t} = useI18n();
    const [notice, setNotice] = useState<OperationNotice>();
    const [release, setRelease] = useState<{end?: number; recovered?: boolean}>();
    useEffect(() => {
        function operation(event: Event) {
            const update = (event as CustomEvent<OperationNotice>).detail;
            if (update.owner === currentOwner()) setNotice(update);
        }
        function maintenance(event: Event) {
            const end = (event as CustomEvent).detail;
            setRelease({end: Number.isSafeInteger(end) && end > Date.now() ? end : undefined});
        }
        window.addEventListener(operationEvent, operation);
        window.addEventListener(maintenanceEvent, maintenance);
        return () => {
            window.removeEventListener(operationEvent, operation);
            window.removeEventListener(maintenanceEvent, maintenance);
        };
    }, []);

    const checking = !!release && !release.recovered;
    useEffect(() => {
        if (!checking) return;
        const controller = new AbortController();
        const timer = window.setInterval(async () => {
            try {
                const response = await authorizedFetch('/api/auth/me', {
                    cache: 'no-store', signal: controller.signal
                }, {retryOnUnauthorized: false});
                if (response.ok && !controller.signal.aborted) setRelease({recovered: true});
            } catch { /* Keep the warning while disconnected. */ }
        }, 20000);
        return () => {controller.abort(); window.clearInterval(timer);};
    }, [checking]);

    useEffect(() => {
        if (!notice || notice.state === 'saved') return;
        const warn = (event: BeforeUnloadEvent) => {
            event.preventDefault();
            event.returnValue = true;
        };
        function leaving(event: MouseEvent) {
            const link = event.target instanceof Element && event.target.closest('a[href]');
            if (!link || event.defaultPrevented || event.ctrlKey || event.metaKey || link.getAttribute('target') === '_blank') return;
            if (!window.confirm(t('operation.leave'))) {
                event.preventDefault();
                event.stopPropagation();
            } else setNotice(undefined);
        }
        window.addEventListener('beforeunload', warn);
        document.addEventListener('click', leaving, true);
        return () => {
            window.removeEventListener('beforeunload', warn);
            document.removeEventListener('click', leaving, true);
        };
    }, [notice, t]);

    if (!release && !notice) return null;
    const time = (value: number) => new Date(value).toLocaleTimeString(locale);
    return <div role="status" aria-live="polite" style={{marginBottom: 16, overflowWrap: 'anywhere'}}>
        {release && <Alert showIcon type={release.recovered ? 'success' : 'warning'}
            message={release.recovered ? t('operation.restored') :
                release.end ? t('operation.window', {time: new Date(release.end).toLocaleString(locale)}) : t('operation.release')} />}
        {notice && <Alert showIcon type={notice.state === 'saved' ? 'success' : notice.state === 'saving' ? 'info' : 'warning'}
            message={t('operation.' + notice.state, {time: time(notice.time)})} />}
    </div>;
}
