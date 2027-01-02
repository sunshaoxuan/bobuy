import {fireEvent,render,screen,waitFor} from '@testing-library/react';
import {I18nProvider} from '../i18n';
import AiSettings from './AiSettings';
const mocks=vi.hoisted(()=>({get:vi.fn(),models:vi.fn(),save:vi.fn(),restore:vi.fn()}));
vi.mock('antd',async()=>{const actual=await vi.importActual<typeof import('antd')>('antd');return {...actual,
 Select:({options,onChange,value,disabled,...rest}:any)=><select aria-label={rest['aria-label']} disabled={disabled} value={value??''} onChange={e=>onChange?.(e.target.value)}><option value=""/>{options.map((o:any)=><option key={o.value} value={o.value}>{o.label}</option>)}</select>};});
vi.mock('../api',()=>({api:{aiSettings:mocks.get,discoverAiModels:mocks.models,saveAiSettings:mocks.save,restoreAiSettings:mocks.restore}}));
const saved={revision:3,endpoint:'https://models.example.test/v1',model:'text-old',apiKeyStored:true,secretKeyReady:true,deploymentCredentialAvailable:false,updatedAt:'2026-12-05T00:00:00Z'};
beforeEach(()=>{vi.clearAllMocks();localStorage.setItem('bobbuy_locale','en-US');mocks.get.mockResolvedValue(saved);});
it('loads live models into a real select, clears stale choices, and saves without reading a secret',async()=>{
 mocks.models.mockResolvedValue({endpoint:saved.endpoint,models:['text-new','text-large']});mocks.save.mockResolvedValue({...saved,revision:4,model:'text-new'});
 render(<I18nProvider><AiSettings/></I18nProvider>);
 const endpoint=await screen.findByLabelText('OpenAI-compatible endpoint');const key=screen.getByLabelText('API key (write only)');
 expect(key).toHaveValue('');expect(screen.getByLabelText('AI model')).toHaveValue('text-old');
 expect(screen.getByText(/Applies to text, batch parsing, purchase requests, vision, OCR, and bridge routes/)).toBeInTheDocument();
 fireEvent.change(key,{target:{value:'fixture-secret'}});expect(screen.getByLabelText('AI model')).toBeDisabled();expect(screen.getByLabelText('AI model')).toHaveValue('');fireEvent.click(screen.getByRole('button',{name:/Load live models/}));
 await waitFor(()=>expect(mocks.models).toHaveBeenCalledWith(saved.endpoint,'fixture-secret'));
 const select=screen.getByLabelText('AI model');expect(select).toBeEnabled();fireEvent.change(select,{target:{value:'text-new'}});
 fireEvent.click(screen.getByRole('button',{name:/Save AI settings/}));
 await waitFor(()=>expect(mocks.save).toHaveBeenCalledWith({revision:3,endpoint:saved.endpoint,model:'text-new',apiKey:'fixture-secret'}));
 await waitFor(()=>expect(key).toHaveValue(''));
 fireEvent.change(endpoint,{target:{value:'https://other.example.test/v1'}});expect(select).toBeDisabled();expect(select).toHaveValue('');
});
it('clears stale candidates and selection when a model refresh fails',async()=>{
 mocks.models.mockRejectedValue(new Error('unavailable'));
 render(<I18nProvider><AiSettings/></I18nProvider>);
 const select=await screen.findByLabelText('AI model');expect(select).toHaveValue('text-old');
 fireEvent.click(screen.getByRole('button',{name:/Load live models/}));
 await screen.findByText('Models could not be loaded. Check the endpoint, credential, and service availability.');
 expect(select).toBeDisabled();expect(select).toHaveValue('');
});
it('preserves the saved selection when a successful refresh still includes it',async()=>{
 mocks.models.mockResolvedValue({endpoint:saved.endpoint,models:['text-new','text-old']});
 render(<I18nProvider><AiSettings/></I18nProvider>);
 const select=await screen.findByLabelText('AI model');
 fireEvent.click(screen.getByRole('button',{name:/Load live models/}));
 await waitFor(()=>expect(mocks.models).toHaveBeenCalled());expect(select).toHaveValue('text-old');
});
it('keeps mail-independent load failure retryable',async()=>{mocks.get.mockResolvedValueOnce(null);render(<I18nProvider><AiSettings/></I18nProvider>);fireEvent.click(await screen.findByRole('button',{name:'Retry AI settings'}));await screen.findByLabelText('OpenAI-compatible endpoint');expect(mocks.get).toHaveBeenCalledTimes(2);});
it('moves only the English restore content and reports restore failures inline',async()=>{
 mocks.restore.mockRejectedValue(new Error('unavailable'));render(<I18nProvider><AiSettings/></I18nProvider>);
 const button=await screen.findByRole('button',{name:/Restore deployment baseline/});const content=button.querySelector('.ai-restore-content');
 expect(content).not.toBeNull();expect(button).not.toHaveClass('ai-restore-content');fireEvent.click(button);
 expect(mocks.restore).not.toHaveBeenCalled();
 const confirm=await screen.findByText('Replace the current AI settings with the deployment baseline?');
 fireEvent.click(confirm.closest('.ant-popconfirm')!.querySelector('button.ant-btn-primary')!);
 await screen.findByText('The deployment baseline could not be restored, so the current settings remain active.');
});
