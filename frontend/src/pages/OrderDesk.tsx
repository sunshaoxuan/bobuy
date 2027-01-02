import './adminEntry.css';
import { useState } from 'react';
import { Card, Typography, List, Avatar, Input, Button, Space, message, Grid } from 'antd';
import { RobotOutlined, UserOutlined, SendOutlined, CheckCircleOutlined, PlusOutlined } from '@ant-design/icons';
import { useI18n } from '../i18n';
import { api } from '../api';

const { Title, Text } = Typography;

interface ChatMessage {
  id: number;
  sender: 'merchant' | 'ai' | 'customer';
  text: string;
  time: string;
}

interface ExtractedItem {
  id: string;
  originalName: string;
  name: string;
  quantity: number;
  note?: string;
  price: number;
  confidence: number;
  status: 'detected' | 'saving' | 'mapped';
  imageUrl?: string;
}

export default function OrderDesk() {
  const { t } = useI18n();
  const screens = Grid.useBreakpoint();
  const isMobile = screens.md !== true;
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [inputValue, setInputValue] = useState('');
  const [extractedItems, setExtractedItems] = useState<ExtractedItem[]>([]);
  const [isParsing, setIsParsing] = useState(false);

  const handleSend = async () => {
    const text = inputValue.trim();
    if (!text || isParsing) return;

    setIsParsing(true);
    setExtractedItems([]);
    const newMessage: ChatMessage = {
      id: Date.now(),
      sender: 'merchant',
      text,
      time: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
    };
    setMessages(prev => [...prev, newMessage]);
    setInputValue('');

    try {
      const parsed = await api.parseOrderText(text);
      const aiSummary = parsed.items.length
        ? `${t('order_desk.detected_prefix')}: ${parsed.items.map((item) => `${item.matchedName} (x${item.quantity})`).join(', ')}`
        : t('order_desk.no_item_detected');
      setMessages(prev => [...prev, {
        id: Date.now() + 1,
        sender: 'ai',
        text: aiSummary,
        time: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
      }]);
      setExtractedItems(parsed.items.map((item) => ({
        id: item.id,
        originalName: item.originalName,
        name: item.matchedName,
        quantity: item.quantity,
        note: item.note,
        price: item.price,
        confidence: item.confidence,
        status: 'detected' as const
      })));
    } catch {
      setInputValue(text);
      setMessages(prev => [...prev, {
        id: Date.now() + 1,
        sender: 'ai',
        text: t('order_desk.parse_failed'),
        time: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
      }]);
    } finally {
      setIsParsing(false);
    }
  };

  const confirmMatch = async (item: ExtractedItem) => {
    if (item.status !== 'detected') return;
    const saving = { ...item, status: 'saving' as const };
    setExtractedItems(prev => prev.map(row => row === item ? saving : row));
    try {
      await api.confirmAiMapping(item.originalName, item.name);
      setExtractedItems(prev => prev.map(row => row === saving ? { ...row, status: 'mapped' } : row));
      message.success(t('adminA.mapped'));
    } catch {
      setExtractedItems(prev => prev.map(row => row === saving ? item : row));
      message.error(t('errors.request_failed'));
    }
  };

  return (
    <div style={{ minHeight: 'calc(100vh - 150px)', display: 'flex', flexDirection: 'column' }} data-testid="orderdesk-root">
      <h1>{t('nav.order_desk')}</h1>

      <div className="desk-columns">
        {/* Chat Area */}
        <Card title={t('purchase.original')} style={{ minWidth: 0, flex: isMobile ? 'none' : 1 }}
          styles={{ body: { display: 'grid', gap: 16, padding: 16 } }}>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
            {messages.map((msg) => (
              <div key={msg.id} style={{ alignSelf: msg.sender === 'merchant' ? 'flex-end' : 'flex-start', maxWidth: '90%', textAlign: msg.sender === 'merchant' ? 'right' : 'left' }}>
                <Space align="start" direction="horizontal" style={{ flexDirection: msg.sender === 'merchant' ? 'row-reverse' : 'row' }}>
                  <Avatar size="small" icon={msg.sender === 'ai' ? <RobotOutlined /> : <UserOutlined />} />
                  <div style={{
                    background: msg.sender === 'merchant' ? 'var(--zen-ink)' : 'var(--zen-bg)',
                    color: msg.sender === 'merchant' ? 'white' : '#000',
                    padding: '8px 16px',
                    borderRadius: 8
                  }}>
                    <div style={{ fontWeight: 600, fontSize: '0.8em', marginBottom: 4, display: 'flex', justifyContent: 'space-between', color: msg.sender === 'merchant' ? '#f4f4ee' : '#605e56' }}>
                      <span>{t(`order_desk.sender.${msg.sender}`)}</span>
                      <span style={{ marginLeft: 8 }}>{msg.time}</span>
                    </div>
                    <div>{msg.text}</div>
                  </div>
                </Space>
              </div>
            ))}
          </div>

          <div style={{ display: 'flex', gap: 8 }}>
            <Input
              aria-label={t('purchase.original')} data-testid="orderdesk-input"
              placeholder={t('order_desk.input_placeholder')}
              value={inputValue}
              onChange={e => setInputValue(e.target.value)}
              onPressEnter={handleSend}
              disabled={isParsing}
            />
            <Button disabled={!inputValue.trim()} type="primary" icon={<SendOutlined />} onClick={handleSend} loading={isParsing} aria-label={t('support.send')} data-testid="orderdesk-send" />
          </div>
        </Card>

        {/* AI Extraction Panel */}
        <Card
          title={<Space><RobotOutlined /> <Title level={5} style={{ margin: 0 }}>{t('order_desk.extraction_title')}</Title></Space>}
          className="desk-review"
          styles={{ body: { padding: 16 } }}
        >
          <div style={{ display: 'flex', flexWrap: 'wrap', justifyContent: 'space-between', alignItems: 'center', marginBottom: 16 }}>
            <Text type="secondary">{extractedItems.length} {t('order_desk.items_detected')}</Text>
            <Button disabled={!extractedItems.length} onClick={()=>setExtractedItems([])} type="link">{t('order_desk.clear_all')}</Button>
          </div>

          <p>{t('adminA.only')}</p>
          <List locale={{emptyText:t('order_desk.no_item_detected')}}
            dataSource={extractedItems}
            renderItem={(item) => (
              <Card size="small" style={{ marginBottom: 12, border: item.status === 'mapped' ? '1px solid #52c41a' : '1px solid #f0f0f0' }}>
                <div style={{ display: 'flex', gap: 12, marginBottom: 8 }}>
                  <div style={{ flex: 1 }}>
                    <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 4 }}>
                      <Text strong style={{ fontSize: '0.9em' }}>{item.name}</Text>
                      {item.status === 'mapped' && <CheckCircleOutlined style={{ color: '#52c41a' }} />}
                    </div>
                     <Text type="secondary" style={{ fontSize: '0.8em' }}>{t('order_desk.qty_label')}: {item.quantity}</Text>
                     {item.note ? <div><Text type="secondary" style={{ fontSize: '0.75em' }}>{t('order_desk.note_label')}: {item.note}</Text></div> : null}
                  </div>
                </div>
                <div style={{ display: 'flex', flexWrap: 'wrap', justifyContent: 'space-between', alignItems: 'center' }}>
                   <Text type="secondary" style={{ fontSize: '0.75em' }}>{t('order_desk.confidence_label')}: {(item.confidence * 100).toFixed(0)}%</Text>
                  <Button
                    size="small"
                    type={item.status === 'mapped' ? 'text' : 'primary'}
                     loading={item.status === 'saving'} disabled={item.status !== 'detected'}
                     icon={item.status === 'mapped' ? <CheckCircleOutlined /> : <PlusOutlined />}
                     onClick={() => void confirmMatch(item)}
                   >
                     {item.status === 'mapped' ? t('adminA.mapped') : t('adminA.mapping')}
                   </Button>
                </div>
              </Card>
            )}
          />

        </Card>
      </div>
    </div>
  );
}
