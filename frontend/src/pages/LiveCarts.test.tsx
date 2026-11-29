import {fireEvent,render,screen} from '@testing-library/react';
import {I18nProvider} from '../i18n';
import LiveCarts from './LiveCarts';

const mocks=vi.hoisted(()=>({merchantChanges:vi.fn(),merchantAdd:vi.fn(),merchantAddForTarget:vi.fn(),merchantTemporary:vi.fn(),merchantDismiss:vi.fn(),merchantLink:vi.fn()}));
vi.mock('../api',()=>({liveCartApi:mocks}));

beforeEach(()=>{vi.resetAllMocks();localStorage.setItem('bobuy_locale','zh-CN');mocks.merchantChanges.mockResolvedValue({changes:[{id:4,merchantId:1,version:1,customerName:'林小姐',openLines:[{id:8,productId:null,quantity:1,unitPrice:null,currency:'JPY',ready:false,settlementId:null,version:0,productName:{},originalRequest:'猕猴桃',requestedName:'猕猴桃',candidates:[{productId:'kiwi',name:{'zh-CN':'绿心猕猴桃'}}]}],openTotal:{amount:0,unpricedLineCount:1}}],version:1});});

it('lets the buyer match, leave, or handle a placeholder without showing internal codes',async()=>{
 mocks.merchantTemporary.mockResolvedValue({id:4,merchantId:1,version:2,customerName:'林小姐',openLines:[{id:8,productId:null,quantity:1,unitPrice:null,currency:'JPY',ready:false,settlementId:null,version:1,productName:{},originalRequest:'猕猴桃',requestedName:'猕猴桃',temporary:true}],openTotal:{amount:0,unpricedLineCount:1}});
 render(<I18nProvider><LiveCarts/></I18nProvider>);
 expect(await screen.findByRole('button',{name:'林小姐'})).toBeInTheDocument();
 expect(screen.getByText('请选择商品')).toBeInTheDocument();
 fireEvent.click(screen.getByRole('button',{name:'现场临时处理'}));
 expect(await screen.findByText('现场临时处理')).toBeInTheDocument();
 expect(screen.queryByText('TEMPORARY')).not.toBeInTheDocument();
 expect(mocks.merchantTemporary).toHaveBeenCalledWith(4,8,1);
});
