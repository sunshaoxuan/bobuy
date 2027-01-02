import {clientLabels} from './clientLabels';
import './client-work.css';
import './adminEntry.css';
import { useState } from 'react';
import { Card, Typography, Avatar, Input, Button, Space, message, Grid } from 'antd';
import { RobotOutlined, UserOutlined, SendOutlined, CheckCircleOutlined, PlusOutlined } from '@ant-design/icons';
import { useI18n } from '../i18n';
import { api } from '../api';

const { Title } = Typography;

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
  const { t,locale } = useI18n();
  const l=clientLabels[locale];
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
      const items=parsed.items.map(item=>({...item,matchedName:item.matchedName===item.id?'':item.matchedName,
        originalName:item.originalName===item.id?'':item.originalName}));
      const aiSummary = items.length
        ? `${t('order_desk.detected_prefix')}: ${items.map((item) => `${item.matchedName||item.originalName||l.check} (x${item.quantity})`).join(', ')}`
        : t('order_desk.no_item_detected');
      setMessages(prev => [...prev, {
        id: Date.now() + 1,
        sender: 'ai',
        text: aiSummary,
        time: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
      }]);
      setExtractedItems(items.map((item) => ({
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
    if (item.status !== 'detected'||!item.name||!item.originalName) return;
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
      <h1 className="section-title">{t('nav.order_desk')}</h1>

      <div className="desk-columns">
        {/* Chat Area */}
        <Card title={t('purchase.original')} style={{ minWidth: 0, flex: isMobile ? 'none' : 1 }}
          styles={{ body: { display: 'grid', gap: 16, padding: 16 } }}>
          {!!messages.length && <div className="client-history">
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
          </div>}

          <div className="client-send">
            <Input
              aria-label={t('purchase.original')} data-testid="orderdesk-input"
              placeholder={t('order_desk.input_placeholder')}
              value={inputValue}
              onChange={e => setInputValue(e.target.value)}
              onPressEnter={e=>{if(!e.nativeEvent.isComposing)void handleSend();}}
              disabled={isParsing}
            />
            <Button disabled={!inputValue.trim()} type="primary" icon={<SendOutlined />} onClick={handleSend} loading={isParsing} aria-label={t('support.send')} data-testid="orderdesk-send">{l.analyze}</Button>
          </div>
          {!inputValue.trim()&&!isParsing&&<small>{t('purchase.example')}</small>}
        </Card>

        {/* AI Extraction Panel */}
        <Card
          title={<Space><RobotOutlined /> <Title level={5} style={{ margin: 0 }}>{t('order_desk.extraction_title')}</Title></Space>}
          className="desk-review"
          styles={{ body: { padding: 16 } }}
        >
          <p>{t('adminA.only')}</p>
          {!!extractedItems.length&&<div className="client-review-bar">
            <strong>{locale==='en-US'&&extractedItems.length===1?'1 item detected':extractedItems.length+' '+t('order_desk.items_detected')}</strong>
            <Button disabled={extractedItems.some(item=>item.status==='saving')} onClick={()=>setExtractedItems([])} type="text">{t('order_desk.clear_all')}</Button>
          </div>}
          {extractedItems.map((item,index)=>(
            <article className="client-match" key={index}>
              {item.originalName&&item.originalName!==item.name&&<small>{t('purchase.original')} · {item.originalName}</small>}
              <strong>{item.name||l.check} × {item.quantity}</strong>
              {item.note&&<div>{t('order_desk.note_label')} · {item.note}</div>}
              <div className="client-review-bar">
                <small>{t('order_desk.confidence_label')} · {(item.confidence * 100).toFixed(0)}%</small>
                {item.name&&item.originalName?<Button
                  type={item.status==='mapped'?'text':'primary'} loading={item.status==='saving'} disabled={item.status!=='detected'}
                  icon={item.status==='mapped'?<CheckCircleOutlined/>:<PlusOutlined/>}
                  onClick={()=>void confirmMatch(item)}>
                  {item.status==='mapped'?t('adminA.mapped'):t('adminA.mapping')}
                </Button>:item.name&&<small>{l.check}</small>}
              </div>
            </article>
          ))}
        </Card>
      </div>
    </div>
  );
}
