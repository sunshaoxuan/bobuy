import {fireEvent,render,screen,within} from '@testing-library/react';
import {I18nProvider} from '../i18n';
import CompactProductCard,{referenceForCard} from './CompactProductCard';
import {saleFixture} from '../test/browseFixtures';
import {priceChange} from '../test/priceDocumentFixtures';
const reference={amount:999999999999,currency:'JPY',unit:'pack',postId:7,itemId:9,state:'EXPIRED' as const};
it('localizes reference and sale units while retaining numeric price and source identity',()=>{
 const v=mount({reference:{...reference,amount:1598,unit:'1箱（42g×40袋）'}});
 expect(v.container.querySelector('.card-price-unit')).toHaveTextContent('1 box (42g×40 bags)');
 expect(v.container.querySelector('.card-price-unit')).toHaveAttribute('title','1 box (42g×40 bags)');
 expect(v.container.querySelector('[data-price-source-item]')).toHaveAttribute('data-price-source-item','9');v.unmount();
 const sale=mount({quote:{...saleFixture(),saleUnit:'6個入'}});
 expect(sale.container.querySelector('.card-price-unit')).toHaveTextContent('6 pieces');
});
it('keeps document state and occurrence identity while ignoring source-only dates',()=>{
 const facts={id:9,name:'Product',referencePrice:0,offerStart:'2026-11-10',offerEnd:'2026-11-11',priceChange:priceChange({amount:0,effectiveAmount:0,promotion:false})};
 expect(referenceForCard(facts,7,'2026-11-11')).toMatchObject({amount:0,postId:7,itemId:9,state:'ACTIVE'});
 expect(referenceForCard({...facts,priceChange:priceChange({state:'EXPIRED',amount:0,effectiveAmount:10,promotion:false})},7,'2026-11-12')?.state).toBe('EXPIRED');
 expect(referenceForCard({...facts,priceChange:undefined},7,'2026-11-12')).toBeUndefined();
});
it('keeps a discount-only fact unknown instead of presenting the discount as a price',()=>{
 expect(referenceForCard({id:9,name:'Product',referencePrice:null,discountAmount:400},7,'2026-11-11')).toBeUndefined();
});
it('keeps the Japanese name in its own small element below the translated heading',()=>{const v=mount({name:'Granola bars',originalName:'グラノーラバー'});expect(screen.getByRole('heading',{name:'Granola bars'})).toBeInTheDocument();expect(v.container.querySelector('.compact-card-native-name')).toHaveTextContent('（グラノーラバー）');expect(v.container.querySelector('h2')).not.toHaveTextContent('グラノーラバー');});
it('shows an original amount and the exact reduction above the reference price',()=>{const v=mount({reference:{...reference,amount:1598,originalPrice:1998,discountAmount:400}});expect(v.container.querySelector('del')).toHaveTextContent('1,998 JPY');expect(v.container.querySelector('.compact-card-reduction')).toHaveTextContent('−400 JPY');expect(v.container.querySelector('.card-reference-value')).toHaveTextContent('1,598');});
it('omits false discounts and discounts on actual sale quotes',()=>{const v=mount({reference:{...reference,amount:100,originalPrice:100,discountAmount:400}});expect(v.container.querySelector('del')).toBeNull();v.unmount();const sale=mount({quote:saleFixture(),reference:{...reference,originalPrice:1998,amount:1598}});expect(sale.container.querySelector('del')).toBeNull();});
function mount(extra={},locale='en-US'){localStorage.setItem('bobbuy_locale',locale);return render(<I18nProvider><CompactProductCard name="Product" itemNumber="ITEM" onOpen={vi.fn()} {...extra}/></I18nProvider>);}
it('shows a source-bound reference amount when no sale quote exists',()=>{const view=mount({reference});const price=view.container.querySelector('[data-price-kind="reference"]')!;expect(within(price as HTMLElement).getByText('Past reference price')).toBeInTheDocument();expect(price).toHaveAttribute('data-price-source-post','7');expect(price).toHaveAttribute('data-price-source-item','9');expect(price.querySelector('strong')).toHaveTextContent('999,999,999,999');expect(price.querySelector('wbr')).toBeNull();});
it('uses an actual zero-price quote ahead of a reference without inventing another amount',()=>{const view=mount({quote:{...saleFixture(),price:0},reference});expect(view.container.querySelector('[data-price-kind="sale"] strong')).toHaveTextContent('0');expect(screen.queryByText('Past reference price')).not.toBeInTheDocument();});
it('keeps an explicit unknown state and five gray stars',()=>{const view=mount();expect(screen.getByText('Price unconfirmed')).toBeInTheDocument();expect(view.container.querySelectorAll('.ant-rate-star-zero')).toHaveLength(5);expect(view.container.querySelector('[data-price-kind="unknown"] strong')).toBeNull();});
it('places only No. and the exact item number above the image without duplicating it',()=>{const view=mount({itemNumber:'00123'});const card=view.container.querySelector('article')!;expect(card.firstElementChild).toHaveClass('compact-card-heading');const code=card.querySelector('.rec-pin-code')!;expect(code.textContent).toBe('No.00123');expect(code).toHaveAttribute('title','Product Code: 00123');expect(card.firstElementChild?.querySelector('.product-popularity')).toBeInTheDocument();expect(card.querySelector(':scope > .product-popularity')).toBeNull();expect(card.querySelectorAll('.rec-pin-code')).toHaveLength(1);expect(card.children[1]).toHaveClass('product-tile');});
it('keeps occurrence identity and opens details from both photo and copy',()=>{const open=vi.fn(),view=mount({occurrenceKey:'7:9',productId:'p',onOpen:open,heading:3});expect(view.container.querySelector('article')).toHaveAttribute('data-occurrence-key','7:9');fireEvent.click(screen.getByRole('button',{name:'Product'}));fireEvent.click(view.container.querySelector('.rec-pin-code')!);expect(open).toHaveBeenCalledTimes(2);expect(screen.getByRole('heading',{level:3,name:'Product'})).toBeInTheDocument();expect(view.container.querySelector('.rec-offer-info,.catalog-card-spec,.product-card-source')).toBeNull();});
it('limits the quick-listing placeholder to the explicit marker and lets an approved image replace it',()=>{const pending=mount({imagePending:true});expect(screen.getByText('Image coming soon')).toBeInTheDocument();pending.unmount();const old=mount();expect(screen.getByText('Product image pending verification')).toBeInTheDocument();old.unmount();mount({imagePending:true,image:'/approved.jpg'});expect(screen.getByRole('img',{name:'Product'})).toHaveAttribute('src','/approved.jpg');expect(screen.queryByText('Image coming soon')).not.toBeInTheDocument();});

it.each([['zh-CN','参考售价'],['zh-TW','參考售價'],['ja-JP','参考販売価格'],['en-US','Ref. price']])(
 'places the localized sale label before a stated zero in %s', (locale,label)=>{
  const view=mount({quote:{...saleFixture(),price:0},reference},locale);
  const money=view.container.querySelector('.card-money')!;
  expect(money.firstElementChild).toHaveTextContent(label);
  expect(money.querySelector('strong')).toHaveTextContent('0');
  expect(money.querySelectorAll('.card-money-label')).toHaveLength(1);
  expect(view.container.querySelector('.card-price-label')).toBeNull();
 });
it('keeps the existing source label and omits the sale label when the quote is pending or has no amount',()=>{
 const pending=mount({quote:saleFixture(),reference,pending:true});
 expect(screen.getByText('Past reference price')).toBeInTheDocument();
 expect(screen.queryByText('Ref. price')).not.toBeInTheDocument();
 pending.unmount();
 mount({quote:{...saleFixture(),price:null}});
 expect(screen.queryByText('Ref. price')).not.toBeInTheDocument();
});
