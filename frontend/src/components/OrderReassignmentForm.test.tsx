import {fireEvent,render,screen} from '@testing-library/react';
import {I18nProvider} from '../i18n';
import OrderReassignmentForm from './OrderReassignmentForm';

vi.mock('antd',async()=>{
  const actual=await vi.importActual<typeof import('antd')>('antd');
  return {...actual,Select:({value,onChange,options=[], 'aria-label':label,disabled}:{value?:number|'none';onChange:(value:number|'none')=>void;options:{value:number|'none';label:string}[];'aria-label':string;disabled?:boolean})=>(
    <select aria-label={label} disabled={disabled} value={value??''} onChange={event=>onChange(options.find(option=>String(option.value)===event.target.value)!.value)}>
      <option value=""/>
      {options.map(option=><option key={String(option.value)} value={String(option.value)}>{option.label}</option>)}
    </select>
  )};
});

it('moves a whole order to no trip and requires confirmation before a paid split',async()=>{
  localStorage.setItem('bobbuy_locale','en-US');
  const submit=vi.fn().mockResolvedValue(undefined);
  render(<I18nProvider><OrderReassignmentForm order={{id:3,businessId:'B',bound:true,lines:[{id:8,itemName:'Tea',quantity:2,unitPrice:5}]}}
    trips={[{id:4,label:'Area · 2099-01-01'}]} busy={false} onSubmit={submit}/></I18nProvider>);
  fireEvent.change(screen.getByRole('combobox',{name:'Destination'}),{target:{value:'none'}});
  fireEvent.click(screen.getByRole('button',{name:'Move order'}));
  expect(submit).toHaveBeenCalledWith({targetTripId:null,lines:undefined,confirmBound:false});
  fireEvent.click(screen.getByRole('checkbox',{name:'Split selected quantities'}));
  expect(screen.getByRole('button',{name:'Move order'})).toBeDisabled();
  fireEvent.click(screen.getByRole('checkbox',{name:'Keep payment and vouchers on this order'}));
  fireEvent.change(screen.getByRole('spinbutton',{name:'Quantity to move Tea'}),{target:{value:'1'}});
  fireEvent.click(screen.getByRole('button',{name:'Move order'}));
  expect(submit).toHaveBeenLastCalledWith({targetTripId:null,lines:[{lineId:8,quantity:1}],confirmBound:true});
});
