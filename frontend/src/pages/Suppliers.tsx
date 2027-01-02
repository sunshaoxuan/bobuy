import './referencePages.css';
import React, { useEffect, useState } from 'react';
import { Table, Button, Modal, Form, Input, Typography, message, Tag } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { PlusOutlined, EditOutlined, SafetyCertificateOutlined } from '@ant-design/icons';
import { api, type MobileSupplier } from '../api';
import { localizedContent, useI18n } from '../i18n';

const { Text } = Typography;

const Suppliers: React.FC = () => {
  const { t, locale } = useI18n();
  const [suppliers, setSuppliers] = useState<MobileSupplier[]>([]);
  const [loading, setLoading] = useState(false);
  const [isModalVisible, setIsModalVisible] = useState(false);
  const [editingSupplier, setEditingSupplier] = useState<MobileSupplier | null>(null);
  const [saving, setSaving] = useState(false);
  const [advanced, setAdvanced] = useState(false);
  const [other, setOther] = useState('');
  const [invalid, setInvalid] = useState(false);
  const [form] = Form.useForm();

  const loadSuppliers = async () => {
    setLoading(true);
    try {
      const data = await api.suppliers();
      setSuppliers(data);
    } catch (error) {
      console.error('Failed to load suppliers:', error);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadSuppliers();
  }, []);

  const ruleFields = [['itemNumberPattern','reference.pattern'], ['preferredLanguage','reference.language']] as const;
  const textFields = (rules:Record<string,unknown>) =>
    ruleFields.filter(([key]) => !(key in rules) || typeof rules[key] === 'string');
  const original = editingSupplier?.onboardingRules;
  const editable = textFields(original ?? {});

  const resetAdvanced = (rules:Record<string,unknown> = {}) => {
    const fields = textFields(rules);
    const rest = Object.entries(rules).filter(([key]) => !fields.some(([field]) => field === key));
    setOther(JSON.stringify(Object.fromEntries(rest), null, 2));
    setAdvanced(false);
    setInvalid(false);
  };

  const handleAdd = () => {
    setEditingSupplier(null);
    resetAdvanced();
    form.resetFields();
    setIsModalVisible(true);
  };

  const handleEdit = (record: MobileSupplier) => {
    setEditingSupplier(record);
    resetAdvanced(record.onboardingRules ?? {});
    form.setFieldsValue({
      name_zh: record.name['zh-CN'],
      name_en: record.name['en-US'],
      description_zh: record.description?.['zh-CN'],
      contactInfo: record.contactInfo,
      ...Object.fromEntries(ruleFields.map(([key]) => [key, typeof record.onboardingRules?.[key] === 'string' ? record.onboardingRules[key] : '']))
    });
    setIsModalVisible(true);
  };

  const handleCancel = () => {
    setIsModalVisible(false);
  };

  const handleSave = async () => {
    if (saving) return;
    setSaving(true);
    try {
      const values = await form.validateFields();
      let rulesObj: Record<string,unknown>;
      try {
        rulesObj = JSON.parse(other);
        if (!rulesObj || Array.isArray(rulesObj) || typeof rulesObj !== 'object' ||
            editable.some(([key]) => Object.prototype.hasOwnProperty.call(rulesObj,key))) {
          throw new Error();
        }
      } catch {
        setAdvanced(true);
        setInvalid(true);
        return;
      }
      for (const [key] of editable) {
        if (values[key] || original?.[key] === '') rulesObj[key] = values[key] ?? '';
      }
      const payload: MobileSupplier = {
        id: editingSupplier?.id ?? crypto.randomUUID(),
        name: { ...editingSupplier?.name, 'zh-CN': values.name_zh, 'en-US': values.name_en || values.name_zh },
        description: { ...editingSupplier?.description, 'zh-CN': values.description_zh || '' },
        contactInfo: values.contactInfo,
        onboardingRules: Object.keys(rulesObj).length || original ? rulesObj : original
      };

      if (editingSupplier) {
        await api.updateSupplier(editingSupplier.id, payload);
        message.success(t('suppliers.updated'));
      } else {
        await api.createSupplier(payload);
        message.success(t('suppliers.created'));
      }
      setIsModalVisible(false);
      loadSuppliers();
    } catch (error) {
      if (!(error && typeof error === 'object' && 'errorFields' in error)) message.error(t('errors.request_failed'));
    } finally {
      setSaving(false);
    }
  };

  const columns: ColumnsType<MobileSupplier> = [
    {
      title: t('region.supplier'),
      key: 'name',
      render: (_, record) => <strong>{localizedContent(record.name,locale) || t('common.unknown')}</strong>,
    },
    {
      title: t('suppliers.rules_column'),
      key: 'rules',
      render: (_, record) => (
        record.onboardingRules && Object.keys(record.onboardingRules).length > 0 ? (
          <Tag icon={<SafetyCertificateOutlined />}>
            {t('suppliers.rule_count',{count:Object.keys(record.onboardingRules).length})}
          </Tag>
        ) : <Text type="secondary">{t('reference.none')}</Text>
      )
    },
    {
      title: t('common.actions'),
      key: 'actions',
      width: 132,
      render: (_, record) => (
        <Button aria-label={t('common.edit')+' '+localizedContent(record.name,locale)} icon={<EditOutlined />} onClick={() => handleEdit(record)}>
          {t('common.edit')}
        </Button>
      ),
    },
  ];

  return (
    <div className="page-card reference-page supplier-reference">
      <div className="supplier-header">
        <div>
          <h1 className="section-title" data-testid="suppliers-title">{t('suppliers.title')}</h1>
          <Text type="secondary">{t('suppliers.helper')}</Text>
        </div>
        <Button type="primary" icon={<PlusOutlined />} onClick={handleAdd} data-testid="suppliers-submit">

          {t('suppliers.add')}
        </Button>
      </div>

      <Table
        dataSource={suppliers}
        columns={columns}
        rowKey="id"
        loading={loading}
        pagination={false}
        className="supplier-list" tableLayout="fixed"
      />

      <Modal
        title={editingSupplier ? t('suppliers.edit') : t('suppliers.add')}
        open={isModalVisible}
        onOk={handleSave}
        onCancel={handleCancel}
        className="supplier-editor"
        centered
        okText={t('reference.save')}
        confirmLoading={saving}
        closable={!saving}
        maskClosable={false}
        keyboard={!saving}
        cancelButtonProps={{disabled:saving}}
        width={600}
        destroyOnClose
      >
        <Form disabled={saving} form={form} layout="vertical">
          <div className="supplier-names">
            <Form.Item name="name_zh" label={t('suppliers.name_zh')} rules={[{ required: true }]}>
              <Input.TextArea autoSize placeholder={t('suppliers.name_example')} />
            </Form.Item>
            <Form.Item name="name_en" label={t('suppliers.name_en')}>
              <Input.TextArea autoSize placeholder="Costco Wholesale" />
            </Form.Item>
          </div>
          <Form.Item name="description_zh" label={t('suppliers.description')}>
            <Input />
          </Form.Item>
          <Form.Item name="contactInfo" label={t('suppliers.contact')}>
            <Input />
          </Form.Item>
          <h3>{t('suppliers.rules_column')}</h3>
          {editable.map(([key,label]) => <Form.Item key={key} name={key} label={t(label)}>
            <Input.TextArea autoSize />
          </Form.Item>)}
          <Button htmlType="button" aria-expanded={advanced} aria-controls="supplier-extra"
            onClick={() => setAdvanced(!advanced)}>{t('reference.advanced')} {advanced ? '▴' : '▾'}</Button>
          <div id="supplier-extra" hidden={!advanced}>
            {advanced && <Form.Item label={t('reference.other')} htmlFor="supplier-other"
              extra={t('reference.help')} validateStatus={invalid ? 'error' : undefined}
              help={invalid ? t('reference.invalid') : undefined}>
              <Input.TextArea id="supplier-other" value={other} rows={5} spellCheck={false}
                onChange={event => { setOther(event.target.value); setInvalid(false); }} />
            </Form.Item>}
          </div>
        </Form>
      </Modal>
    </div>
  );
};

export default Suppliers;
