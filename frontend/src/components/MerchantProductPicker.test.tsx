import {fireEvent,render,screen,waitFor} from '@testing-library/react';
import {Form,Modal} from 'antd';
import {I18nProvider} from '../i18n';
import {authorizedFetch} from '../api';
import {MerchantProductField} from './MerchantProductPicker';

vi.mock('../api',()=>({authorizedFetch:vi.fn()}));

it('keeps the first page on failure, retries the trip page and returns the selected id without submitting',async()=>{
  localStorage.setItem('bobbuy_locale','en-US');
  const page=(number:string,hasNext:boolean)=>new Response(JSON.stringify({data:{items:[
    {id:'product-'+number,number,name:{'en-US':'Milk'},currency:'JPY',unit:'box',price:500}
  ],hasNext}}));
  const read=vi.mocked(authorizedFetch);
  read.mockResolvedValueOnce(page('98109',true)).mockRejectedValueOnce(new Error())
    .mockResolvedValueOnce(page('1495250',false));
  const finish=vi.fn(),pick=vi.fn();
  render(<I18nProvider><Modal open footer={null}>
    <Form onFinish={finish}><Form.Item name="productId">
      <MerchantProductField tripId={73} currency="JPY" quantity={4} onPick={pick}/>
    </Form.Item><button type="submit">Save line</button></Form>
  </Modal></I18nProvider>);
  fireEvent.click(screen.getByText('Search full catalog'));
  fireEvent.click(await screen.findByText('Load more'));
  const alert=await screen.findByRole('alert');
  expect(screen.getByText(/98109/)).toBeVisible();
  fireEvent.click(alert.querySelector('button')!);
  fireEvent.click(await screen.findByText(/1495250/));
  expect(read.mock.calls[2][0]).toBe('/api/merchant/trips/73/customers/product-lookup?q=&page=1&currency=JPY');
  fireEvent.click(screen.getByText('Confirm selection'));
  await waitFor(()=>expect(pick).toHaveBeenCalledWith(expect.objectContaining({id:'product-1495250'})));
  expect(finish).not.toHaveBeenCalled();
  fireEvent.click(screen.getByText('Save line'));
  await waitFor(()=>expect(finish).toHaveBeenCalledWith({productId:'product-1495250'}));
});
