import AuditEntry from '../components/AuditEntry';
import React, { useEffect, useState } from 'react';
import { Card, Result, Space, Spin, Tag, Typography, Button, Select } from 'antd';
import { CheckCircleOutlined, WarningOutlined, ArrowLeftOutlined } from '@ant-design/icons';
import { useParams, useNavigate } from 'react-router-dom';
import { api, ChatMessage, FinancialAuditLog } from '../api';
import { useI18n } from '../i18n';

const { Title, Text } = Typography;

function actorKey(record: ChatMessage) {
    return String(record.metadata?.operatorId ?? '').trim() || String(record.senderId ?? '').trim();
}

function recordContext(record: ChatMessage, locale: string) {
    const meta = record.metadata;
    const snapshot = meta?.productSnapshot;
    const name = [meta?.productName, snapshot?.productName].find(value =>
        typeof value === 'string' && value.trim() && value.trim() !== meta?.productId && value.trim() !== snapshot?.productId &&
        !/^(?:\d+|[a-f0-9]{8}-[a-f0-9-]{27}|(?:sku|product|item|id|v|version)[-_: ]*\d+|[A-Z]+(?:_[A-Z0-9]+)+)$/i.test(value.trim()));
    const time = [meta?.decisionAt, meta?.publishedAt, record.createdAt].find(value => value && Number.isFinite(Date.parse(value)));
    return [name, time && new Date(time).toLocaleString(locale)].filter(Boolean).join(' · ');
}

export default function ZenAuditView() {
    const { tripId } = useParams<{ tripId: string }>();
    const navigate = useNavigate();
    const { t, locale } = useI18n();
    const [loading, setLoading] = useState(true);
    const [logs, setLogs] = useState<FinancialAuditLog[]>([]);
    const [chatRecords, setChatRecords] = useState<ChatMessage[]>([]);
    const [integrity, setIntegrity] = useState<{ isValid: boolean } | null>(null);
    const [reference, setReference] = useState<ChatMessage>();
    const [publishStatusFilter, setPublishStatusFilter] = useState('ALL');
    const [candidateDecisionFilter, setCandidateDecisionFilter] = useState('ALL');
    const [recordLimit, setRecordLimit] = useState(20);

    useEffect(() => {
        if (tripId) {
            const id = parseInt(tripId);
            Promise.all([
                api.getFinancialAuditLogs(id),
                api.checkFinancialAuditIntegrity(id),
                api.getTripChat(id)
            ]).then(([l, i, c]) => {
                setLogs(l);
                setIntegrity(i);
                setChatRecords(c);
                setLoading(false);
            }).catch(() => setLoading(false));
        }
    }, [tripId]);

    const chatClosureRecords = chatRecords.filter((record) => record.type === 'IMAGE' && Boolean(record.metadata?.imageFlowStatus));
    // A reference is a local list position. Actor keys never become option labels or values.
    const records = chatClosureRecords.map((record, index) => ({
        record, index,
        label: [t('audit.record', {count:index + 1}), recordContext(record, locale)].filter(Boolean).join(' · ')
    }));
    const selected = records.find(({record}) => record === reference);
    const filteredChatClosureRecords = records.filter(({record}) => {
        const operatorMatches = !selected || actorKey(record) === actorKey(selected.record);
        const publishMatches = publishStatusFilter === 'ALL'
            ? true
            : String(record.metadata?.imageFlowStatus ?? '') === publishStatusFilter;
        const decisionMatches = candidateDecisionFilter === 'ALL'
            ? true
            : String(record.metadata?.candidateSelectionResult ?? '') === candidateDecisionFilter;
        return operatorMatches && publishMatches && decisionMatches;
    });

    if (loading) {
        return (
            <div style={{ display: 'flex', justifyContent: 'center', padding: '100px' }}>
                <Spin size="large" />
            </div>
        );
    }

    return (
        <div className="zen-audit-container">
            <header className="zen-audit-header">
                <Space direction="vertical" size={4} style={{ width: '100%' }}>
                    <Button 
                        type="text" 
                        icon={<ArrowLeftOutlined />} 
                        onClick={() => navigate(-1)} 
                        aria-label={t('mobile.back')} className="zen-back-button"
                    />
                    <Title level={1} className="zen-audit-title" data-testid="zen-audit-title">
                        {t('zen_audit.scroll_title')}
                    </Title>
                    {integrity?.isValid ? (
                        <Tag color="success" icon={<CheckCircleOutlined />} className="zen-status-tag">
                            {t('zen_audit.integrity_verified')}
                        </Tag>
                    ) : (
                        <Tag color="error" icon={<WarningOutlined />} className="zen-status-tag">
                            {t('zen_audit.broken')}
                        </Tag>
                    )}
                </Space>
            </header>

            <main className="zen-audit-scroll">
                <Card className="zen-audit-pill-card">
                    <Space direction="vertical" size={12} style={{ width: '100%' }}>
                        <Text strong>{t('audit.search_title')}</Text>
                        <div className="audit-filters">
                            <div className="audit-reference">
                                <Text>{t('audit.sameOperator')}</Text>
                                <Select
                                    aria-label={t('audit.operator')} data-testid="zen-audit-operator-filter"
                                    value={selected?.index ?? -1}
                                    onChange={index => setReference(records[index]?.record)}
                                    virtual={false}
                                    popupClassName="audit-reference-options"
                                    options={[
                                        {value:-1, label:t('audit.allOperators')},
                                        ...records.filter(({record}) => actorKey(record)).map(({index,label}) => ({value:index,label}))
                                    ]}
                                />
                            </div>
                            <Select
                                aria-label={t('audit.all_statuses')} value={publishStatusFilter}
                                onChange={setPublishStatusFilter}
                                options={[
                                    { label: t('audit.all_statuses'), value: 'ALL' },
                                    ...['PENDING_CONFIRMATION', 'MATCHED_EXISTING_PRODUCT', 'CANDIDATE_SELECTED', 'TEMP_PRODUCT_CREATED', 'PUBLISHED_TO_MARKET', 'PUBLISH_FAILED'].map(value => ({ label:t(`chat.image_status.${value}`), value }))
                                ]}
                            />
                            <Select
                                aria-label={t('audit.all_decisions')} value={candidateDecisionFilter}
                                onChange={setCandidateDecisionFilter}
                                options={[
                                    { label: t('audit.all_decisions'), value: 'ALL' },
                                    ...['EXACT_MATCH', 'SELECTED_CANDIDATE', 'CREATED_TEMP_PRODUCT'].map(value => ({ label:t(`audit.decision.${value}`), value }))
                                ]}
                            />
                            <Select
                                aria-label={t('audit.limit',{count:recordLimit})} value={recordLimit}
                                onChange={setRecordLimit}
                                options={[
                                    { label: t('audit.limit',{count:20}), value: 20 },
                                    { label: t('audit.limit',{count:50}), value: 50 },
                                    { label: t('audit.limit',{count:100}), value: 100 }
                                ]}
                            />
                        </div>
                        <Text type="secondary">
                            {t('audit.hits',{count:filteredChatClosureRecords.length,total:chatClosureRecords.length})}
                        </Text>
                        {filteredChatClosureRecords.slice(0, recordLimit).map(({record, index, label}) => (
                            <div key={record.id ?? `chat-closure-${index}`} className="zen-val-block">
                                <div>{label}</div>
                                <Space wrap>
                                    <Tag>{record.metadata?.imageFlowStatus && ['PENDING_CONFIRMATION','MATCHED_EXISTING_PRODUCT','CANDIDATE_SELECTED','TEMP_PRODUCT_CREATED','PUBLISHED_TO_MARKET','PUBLISH_FAILED'].includes(record.metadata.imageFlowStatus) ? t(`chat.image_status.${record.metadata.imageFlowStatus}`) : t('common.unknown')}</Tag>
                                    <Tag>{record.metadata?.candidateSelectionResult && ['EXACT_MATCH','SELECTED_CANDIDATE','CREATED_TEMP_PRODUCT'].includes(record.metadata.candidateSelectionResult) ? t(`audit.decision.${record.metadata.candidateSelectionResult}`) : t('common.not_applicable')}</Tag>
                                </Space>
                            </div>
                        ))}
                    </Space>
                </Card>
                {logs.length === 0 ? (
                    <Result title={t('audit.empty')} />
                ) : (
                    logs.map((log) => (
                        <Card key={log.id} className="zen-audit-pill-card">
                            <AuditEntry log={log}/>
                        </Card>
                    ))
                )}
            </main>

            <style>{`
                .zen-audit-container {
                    max-width: 980px;
                    width: 100%;
                    margin: 0 auto;
                    background: var(--zen-bg);
                    min-height: 100vh;
                    padding: 0;
                    overflow-wrap: anywhere;
                    box-sizing: border-box;
                }
                .zen-audit-header {
                    margin-bottom: 24px;
                }
                .zen-audit-title {
                    font-weight: 650;
                    letter-spacing: 0;
                    margin-bottom: 0.5rem !important;
                }
                .zen-audit-header .zen-audit-title { font-size: clamp(24px, 3vw, 32px); }
                .zen-audit-header .zen-status-tag.ant-tag-success { color: #24543c; }
                .zen-audit-header .zen-status-tag.ant-tag-error { color: #a42823; }
                .zen-audit-container .ant-tag { white-space: normal; max-width: 100%; }
                .zen-status-tag {
                    border: none;
                    background: transparent;
                    font-size: 13px;
                }
                .zen-audit-scroll {
                    display: flex;
                    flex-direction: column;
                    gap: 1.5rem;
                }
                .zen-audit-pill-card {
                    background: white;
                    font-variant-numeric: tabular-nums;
                    border: 1px solid var(--admin-border);
                }
                .audit-filters {
                    display: grid;
                    grid-template-columns: repeat(auto-fit,minmax(min(190px,100%),1fr));
                    gap: 12px;
                }
                .audit-reference { grid-column: 1 / -1; display: grid; gap: 6px; }
                .audit-reference .ant-select { width: 100%; min-width: 0; }
                .audit-reference-options .ant-select-item-option { min-height: 44px; align-items: center; }
                .audit-reference-options .ant-select-item-option-content,
                .audit-reference .ant-select .ant-select-selection-item { white-space: normal; overflow-wrap: anywhere; line-height: 1.5; }
                .audit-reference .ant-select.ant-select-single { height: auto; min-height: 44px; }
                .audit-reference .ant-select.ant-select-single .ant-select-selector { height: auto; min-height: 44px; padding-block: 8px; }
                .zen-audit-container .zen-val-block { display: grid; gap: 6px; }
                .audit-filters > * { min-width: 0; }
            `}</style>
        </div>
    );
}
