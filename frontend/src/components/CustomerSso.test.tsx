import {fireEvent, render, screen, waitFor} from '@testing-library/react';
import {I18nProvider} from '../i18n';
import CustomerSso from './CustomerSso';

const mocks = vi.hoisted(() => ({
  config:vi.fn(), session:vi.fn(), link:vi.fn(), token:vi.fn(), prepare:vi.fn(), persist:vi.fn(),
}));
vi.mock('../api', () => ({api:{auth:{
  customerSsoConfig:mocks.config, customerSsoSession:mocks.session, linkCustomerSso:mocks.link,
}}}));
vi.mock('../customerFirebase', () => ({prepareCustomerFirebase:mocks.prepare}));
vi.mock('../authStorage', () => ({storeAuthSession:mocks.persist}));

const config = {googleEnabled:true, appleEnabled:true, appId:'synthetic', authDomain:'firebase.example.test',
  apiKey:'synthetic-public', projectId:'fixture-project'};
const mount = (props:React.ComponentProps<typeof CustomerSso> = {}) =>
  render(<I18nProvider><CustomerSso {...props} /></I18nProvider>);

beforeEach(() => {
  vi.resetAllMocks();
  localStorage.setItem('bobbuy_locale','en-US');
  mocks.config.mockResolvedValue(config);
  mocks.prepare.mockReturnValue(mocks.token);
  mocks.token.mockResolvedValue('synthetic-id-token');
});

it.each([null, {...config,googleEnabled:false,appleEnabled:false}, {...config,projectId:undefined}])(
  'hides the buttons and avoids SDK startup without enabled and complete configuration', async result => {
    mocks.config.mockResolvedValue(result);
    mount();
    await waitFor(() => expect(mocks.config).toHaveBeenCalledOnce());
    expect(screen.queryByRole('button',{name:/Continue with/})).not.toBeInTheDocument();
    expect(mocks.prepare).not.toHaveBeenCalled();
  },
);

it('enables Google independently and stores only a Bobuy session after exchange', async () => {
  mocks.config.mockResolvedValue({...config,appleEnabled:false});
  const session = {accessToken:'synthetic-bobuy-session'};
  mocks.session.mockResolvedValue(session);
  const afterLogin = vi.fn();
  mount({afterLogin});
  fireEvent.click(await screen.findByRole('button',{name:'Continue with Google'}));
  expect(screen.queryByRole('button',{name:'Continue with Apple'})).not.toBeInTheDocument();
  await waitFor(() => expect(mocks.persist).toHaveBeenCalledWith(session));
  expect(mocks.token).toHaveBeenCalledWith('google.com', 'sign-in');
  expect(mocks.session).toHaveBeenCalledWith({provider:'google.com',idToken:'synthetic-id-token'});
  expect(afterLogin).toHaveBeenCalledOnce();
});

it('requires current password and explicit Apple action before linking', async () => {
  mocks.config.mockResolvedValue({...config,googleEnabled:false});
  mocks.link.mockResolvedValue(true);
  mount({link:true});
  const button = await screen.findByRole('button',{name:'Link Apple'});
  expect(button).toBeDisabled();
  expect(screen.queryByRole('button',{name:'Link Google'})).not.toBeInTheDocument();
  const password = screen.getByLabelText('Current Bobuy password');
  fireEvent.change(password,{target:{value:'synthetic-password'}});
  expect(mocks.token).not.toHaveBeenCalled();
  fireEvent.click(button);
  expect(await screen.findByText('Sign-in method linked.')).toBeInTheDocument();
  expect(mocks.token).toHaveBeenCalledWith('apple.com', 'link');
  expect(mocks.link).toHaveBeenCalledWith({provider:'apple.com',idToken:'synthetic-id-token',password:'synthetic-password'});
  expect(password).toHaveValue('');
  expect(mocks.persist).not.toHaveBeenCalled();
});

it('keeps provider failures generic and does not call the exchange endpoint', async () => {
  mocks.token.mockRejectedValue(new Error('synthetic upstream private details'));
  mount();
  fireEvent.click(await screen.findByRole('button',{name:'Continue with Apple'}));
  expect(await screen.findByText('The sign-in window could not complete. Try again.')).toBeInTheDocument();
  expect(screen.queryByText(/private details/)).not.toBeInTheDocument();
  expect(mocks.session).not.toHaveBeenCalled();
});

it('proves an existing provider before selecting another to link', async () => {
  mocks.token.mockImplementation(async provider => 'synthetic-'+provider);
  mocks.link.mockResolvedValue(true);
  mount({link:true});
  fireEvent.click(await screen.findByRole('button',{name:'Use a linked sign-in method'}));
  fireEvent.click(screen.getByRole('button',{name:'Verify with Google'}));
  expect(mocks.link).not.toHaveBeenCalled();
  expect(screen.queryByRole('button',{name:'Link Google'})).not.toBeInTheDocument();
  fireEvent.click(await screen.findByRole('button',{name:'Link Apple'}));
  expect(await screen.findByText('Sign-in method linked.')).toBeInTheDocument();
  expect(mocks.token).toHaveBeenNthCalledWith(1, 'google.com', 'sign-in');
  expect(mocks.token).toHaveBeenNthCalledWith(2, 'apple.com', 'link');
  expect(mocks.link).toHaveBeenCalledWith({provider:'apple.com',idToken:'synthetic-apple.com',
    currentProvider:'google.com',currentIdToken:'synthetic-google.com'});
});
