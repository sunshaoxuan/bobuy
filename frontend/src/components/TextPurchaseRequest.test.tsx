import {fireEvent,render,screen,waitFor} from '@testing-library/react';
import {I18nProvider} from '../i18n';
import type {LiveCart,LiveCartLine} from '../api';
import TextPurchaseRequest from './TextPurchaseRequest';

const mocks=vi.hoisted(()=>({customer:vi.fn(),addText:vi.fn(),change:vi.fn(),link:vi.fn(),unlink:vi.fn(),undo:vi.fn()}));
vi.mock('../api',()=>({liveCartApi:mocks}));
vi.mock('./PurchaseProductPicker',()=>({default:({onChoose}:{onChoose:(id:string)=>void})=><button onClick={()=>onChoose('catalog-2')}>Choose catalog fixture</button>}));
vi.mock('./PurchaseVoiceHost',()=>({default:()=>null}));

const line=(id:number,over:Partial<LiveCartLine>={}):LiveCartLine=>({id,productId:null,quantity:1,unitPrice:null,currency:'JPY',ready:false,settlementId:null,version:0,productName:{},originalRequest:'草莓',requestedName:'草莓',quantityConfirmed:true,...over});
const cart=(version:number,openLines:LiveCartLine[]):LiveCart=>({id:4,merchantId:1,version,openLines,openTotal:{amount:0,unpricedLineCount:0}});

beforeEach(()=>{vi.resetAllMocks();localStorage.setItem('bobuy_locale','zh-CN');mocks.customer.mockResolvedValue([]);});

it('shows a matched line, choices, an unmatched placeholder, and items already in the cart',async()=>{
 const matched=line(1,{productId:'kiwi',requestedName:'黄心猕猴桃',originalRequest:'黄心猕猴桃两箱',productName:{'zh-CN':'绿心猕猴桃'},quantity:2,quantityConfirmed:true});
 const choice=line(2,{requestedName:'猕猴桃',originalRequest:'猕猴桃',candidates:[{productId:'gold',name:{'zh-CN':'黄心猕猴桃'},itemNumber:'SKU-1'},{productId:'green',name:{'zh-CN':'绿心猕猴桃'},itemNumber:'SKU-2'}]});
 const placeholder=line(3,{requestedName:'草莓',originalRequest:'草莓一盒'});
 mocks.customer.mockResolvedValue([cart(2,[matched,choice,placeholder])]);
 render(<I18nProvider><TextPurchaseRequest merchantId={1} enabled/></I18nProvider>);
 expect(await screen.findByText('绿心猕猴桃')).toBeInTheDocument();
 expect(screen.getAllByText('已匹配').length).toBeGreaterThan(0);
 expect(screen.getByText('请选择商品')).toBeInTheDocument();
 expect(screen.getByText('未能匹配，先按原文保留')).toBeInTheDocument();
 expect(screen.getByRole('button',{name:'黄心猕猴桃 · SKU-1'})).toBeInTheDocument();
 expect(screen.queryByText('MATCHED')).not.toBeInTheDocument();
 expect(screen.queryByText('text-green')).not.toBeInTheDocument();
});

it('keeps the draft and reuses the operation id when recognition fails',async()=>{
 mocks.addText.mockRejectedValueOnce(new Error('没能把这段文字拆成商品，原文还在，请重试或按原文加入'));
 render(<I18nProvider><TextPurchaseRequest merchantId={1} enabled/></I18nProvider>);
 await waitFor(()=>expect(mocks.customer).toHaveBeenCalled());
 fireEvent.click(screen.getByRole('button',{name:'文字请购'}));
 fireEvent.change(screen.getByLabelText('请购原文'),{target:{value:'两箱猕猴桃'}});
 fireEvent.click(screen.getByRole('button',{name:'识别并加入'}));
 expect(await screen.findByText(/没能把这段文字拆成商品/)).toBeInTheDocument();
 expect(screen.queryByText(/CART_/)).not.toBeInTheDocument();
 const operationId=mocks.addText.mock.calls[0][0].operationId;
 mocks.addText.mockResolvedValue({batchId:'b',cart:cart(1,[line(1)]),replayed:true,alreadyPresent:[{lineId:9,name:{'zh-CN':'牛奶'},requestedName:'牛奶',quantity:1}]});
 fireEvent.click(screen.getByRole('button',{name:'识别并加入'}));
 await screen.findByText(/已经在购物车里/);
 expect(screen.getByText(/牛奶/)).toBeInTheDocument();
 expect(mocks.addText.mock.calls[1][0].operationId).toBe(operationId);
});

it('offers undo only for newly inserted lines and uses the exact returned version',async()=>{
 const added=line(11,{requestBatchId:'new-batch'});
 mocks.addText.mockResolvedValue({batchId:'new-batch',cart:cart(7,[added]),replayed:false,alreadyPresent:[]});
 mocks.undo.mockResolvedValue(cart(8,[]));
 render(<I18nProvider><TextPurchaseRequest merchantId={1} enabled/></I18nProvider>);
 await waitFor(()=>expect(mocks.customer).toHaveBeenCalled());
 fireEvent.click(screen.getByRole('button',{name:'文字请购'}));
 fireEvent.change(screen.getByLabelText('请购原文'),{target:{value:'草莓'}});
 fireEvent.click(screen.getByRole('button',{name:'识别并加入'}));
 fireEvent.click(await screen.findByRole('button',{name:'撤销这次加入'}));
 await waitFor(()=>expect(mocks.undo).toHaveBeenCalledWith('new-batch',7));
 expect(screen.queryByRole('button',{name:'撤销这次加入'})).not.toBeInTheDocument();
});

it.each([
 ['an idempotent replay',true,[line(12,{requestBatchId:'same-batch'})]],
 ['a request that added no lines',false,[line(13,{requestBatchId:'older-batch'})]],
])('does not offer undo for %s',async(_label,replayed,openLines)=>{
 mocks.addText.mockResolvedValue({batchId:'same-batch',cart:cart(4,openLines),replayed,alreadyPresent:[]});
 render(<I18nProvider><TextPurchaseRequest merchantId={1} enabled/></I18nProvider>);
 await waitFor(()=>expect(mocks.customer).toHaveBeenCalled());
 fireEvent.click(screen.getByRole('button',{name:'文字请购'}));
 fireEvent.change(screen.getByLabelText('请购原文'),{target:{value:'草莓'}});
 fireEvent.click(screen.getByRole('button',{name:'识别并加入'}));
 await screen.findByText('已加入购物车');
 expect(screen.queryByRole('button',{name:'撤销这次加入'})).not.toBeInTheDocument();
});

it('removes the stale undo action and refreshes after a version conflict',async()=>{
 const refresh=vi.fn().mockResolvedValue(undefined);
 mocks.addText.mockResolvedValue({batchId:'new-batch',cart:cart(7,[line(11,{requestBatchId:'new-batch'})]),replayed:false,alreadyPresent:[]});
 mocks.undo.mockRejectedValue(new Error('购物车刚刚更新了，请再试一次'));
 render(<I18nProvider><TextPurchaseRequest merchantId={1} enabled onCartRefresh={refresh}/></I18nProvider>);
 await waitFor(()=>expect(mocks.customer).toHaveBeenCalled());
 fireEvent.click(screen.getByRole('button',{name:'文字请购'}));
 fireEvent.change(screen.getByLabelText('请购原文'),{target:{value:'草莓'}});
 fireEvent.click(screen.getByRole('button',{name:'识别并加入'}));
 fireEvent.click(await screen.findByRole('button',{name:'撤销这次加入'}));
 expect(await screen.findByText('购物车刚刚更新了，请再试一次')).toBeInTheDocument();
 expect(screen.queryByRole('button',{name:'撤销这次加入'})).not.toBeInTheDocument();
 expect(refresh).toHaveBeenCalled();
});
