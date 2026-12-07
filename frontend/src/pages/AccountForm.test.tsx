import {render,screen,fireEvent,waitFor} from '@testing-library/react';
import {MemoryRouter} from 'react-router-dom';
import {I18nProvider} from '../i18n';
import {injectAccountCapabilitiesForTests,resetAccountCapabilitiesForTests,type AccountCapabilityState} from '../accountCapabilities';
import {AccountForm} from './Storefront';
const mocks=vi.hoisted(()=>({register:vi.fn(),account:vi.fn(),saved:vi.fn(),login:vi.fn()}));
vi.mock('../api',()=>({api:{auth:{register:mocks.register},registerAccount:mocks.account}}));
vi.mock('../context/UserRoleContext',()=>({useUserRole:()=>({login:mocks.login})}));
vi.mock('../authStorage',()=>({storeAuthSession:mocks.saved}));
const ready=(registrationOpen:boolean,passwordResetAvailable=false):AccountCapabilityState=>({status:'ready',capabilities:{registrationOpen,passwordResetAvailable,emailVerificationRequired:false}});
beforeEach(()=>{localStorage.clear();localStorage.setItem('bobbuy_locale','en-US');vi.clearAllMocks();mocks.account.mockResolvedValue({});mocks.register.mockResolvedValue({});mocks.login.mockResolvedValue(undefined);injectAccountCapabilitiesForTests(ready(true));});
afterEach(()=>{resetAccountCapabilitiesForTests();});
function mount(checkout=false){return render(<I18nProvider><MemoryRouter><AccountForm checkout={checkout} afterLogin={()=>{}}/></MemoryRouter></I18nProvider>);}
it.each([false,true])('self-service registration never displays or submits identity choices (checkout=%s)',async checkout=>{
 mount(checkout);
 expect(screen.queryByRole('checkbox')).not.toBeInTheDocument();expect(document.querySelector('[name=roles]')).toBeNull();
 fireEvent.change(screen.getByLabelText(/username/i),{target:{value:'customer_only'}});fireEvent.change(screen.getByLabelText(/^email/i),{target:{value:'customer@example.com'}});fireEvent.change(screen.getByLabelText(/^password/i),{target:{value:'valid-password'}});fireEvent.submit(document.querySelector('form')!);
 const call=checkout?mocks.register:mocks.account;await waitFor(()=>expect(call).toHaveBeenCalledTimes(1));expect(call.mock.calls[0]).toEqual([{username:'customer_only',password:'valid-password',email:'customer@example.com'}]);
});
it.each([false,true])('closed registration shows the localized card and keeps sign-in usable (checkout=%s)',async checkout=>{
 injectAccountCapabilitiesForTests(ready(false,true));mount(checkout);
 expect(screen.getByRole('status')).toHaveTextContent('New sign-ups are not open yet. You can still sign in with an existing account.');
 expect(screen.queryByLabelText(/^email/i)).not.toBeInTheDocument();
 expect(screen.queryByRole('button',{name:'Register and continue'})).not.toBeInTheDocument();
 expect(screen.getByRole('link',{name:'Forgot password?'})).toBeInTheDocument();
 fireEvent.change(screen.getByLabelText(/username/i),{target:{value:'customer_only'}});fireEvent.change(screen.getByLabelText(/^password/i),{target:{value:'valid-password'}});fireEvent.submit(document.querySelector('form')!);
 await waitFor(()=>expect(mocks.login).toHaveBeenCalledWith('customer_only','valid-password'));
 expect(mocks.register).not.toHaveBeenCalled();expect(mocks.account).not.toHaveBeenCalled();
 expect(screen.queryByText('The site is being updated')).not.toBeInTheDocument();
 expect(screen.queryByText(/RELEASE_MAINTENANCE/)).not.toBeInTheDocument();
});
it('hides password recovery on the open registration form until recovery is available',()=>{
 injectAccountCapabilitiesForTests(ready(true,false));mount();
 expect(screen.queryByRole('link',{name:'Forgot password?'})).not.toBeInTheDocument();
 fireEvent.click(screen.getByText('Sign in'));
 expect(screen.queryByRole('link',{name:'Forgot password?'})).not.toBeInTheDocument();
});
it('shows the connection card instead of maintenance copy when capabilities cannot be loaded',()=>{
 injectAccountCapabilitiesForTests({status:'unavailable'});mount();
 expect(screen.getByRole('status')).toHaveTextContent('We cannot connect right now. Please try again.');
 expect(screen.getByRole('button',{name:'Try again'})).toBeInTheDocument();
 expect(screen.queryByLabelText(/^email/i)).not.toBeInTheDocument();
 expect(screen.queryByText('The site is being updated')).not.toBeInTheDocument();
 expect(document.body).not.toHaveTextContent('RELEASE_MAINTENANCE');
 expect(document.body).not.toHaveTextContent('ACCOUNT_UNAVAILABLE');
});
it.each(['Release maintenance in progress','The site is being updated','RELEASE_MAINTENANCE','Failed to fetch'])('registration submit replaces %s with customer copy',async raw=>{
 mocks.register.mockRejectedValue(new Error(raw));mount(true);
 fireEvent.change(screen.getByLabelText(/username/i),{target:{value:'customer_only'}});fireEvent.change(screen.getByLabelText(/^email/i),{target:{value:'customer@example.com'}});fireEvent.change(screen.getByLabelText(/^password/i),{target:{value:'valid-password'}});fireEvent.submit(document.querySelector('form')!);
 const expected=/Failed to fetch/.test(raw)?'We cannot connect right now. Please try again.':'New sign-ups are not open yet. You can still sign in with an existing account.';
 expect(await screen.findByText(expected)).toBeInTheDocument();
 expect(screen.queryByText(raw)).not.toBeInTheDocument();
 expect(screen.queryByText('The site is being updated')).not.toBeInTheDocument();
});

it.each([false,true])('shows a pending-review receipt without storing a session (checkout=%s)', async checkout => {
  const register = checkout ? mocks.register : mocks.account;
  register.mockResolvedValueOnce({pendingReview:true});
  mount(checkout);
  fireEvent.change(screen.getByLabelText(/username/i), {target:{value:'review_customer'}});
  fireEvent.change(screen.getByLabelText(/^email/i), {target:{value:'review@example.com'}});
  fireEvent.change(screen.getByLabelText(/^password/i), {target:{value:'valid-password'}});
  fireEvent.submit(document.querySelector('form')!);
  expect(await screen.findByText('Application received. Sign in after an administrator approves your account.')).toBeInTheDocument();
  expect(screen.queryByLabelText(/^email/i)).not.toBeInTheDocument();
  expect(mocks.saved).not.toHaveBeenCalled();
  expect(mocks.login).not.toHaveBeenCalled();
});
