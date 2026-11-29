import {act, render, screen} from '@testing-library/react';
import {useAccountCapabilities, resetAccountCapabilitiesForTests} from './accountCapabilities';

function Probe() {
  const capabilities = useAccountCapabilities();
  if (capabilities.status === 'loading') return <p>loading</p>;
  if (capabilities.status === 'unavailable') return <p>unavailable</p>;
  return <p>{capabilities.capabilities.registrationOpen ? 'open' : 'closed'}</p>;
}

const payload = (registrationOpen: boolean) => new Response(JSON.stringify({data: {
  registrationOpen, passwordResetAvailable: false, emailVerificationRequired: registrationOpen,
}}), {status: 200});

beforeEach(() => { resetAccountCapabilitiesForTests(); vi.useFakeTimers(); });
afterEach(() => { vi.useRealTimers(); resetAccountCapabilitiesForTests(); });

it('refreshes mounted readers when the capability cache expires', async () => {
  const fetch = vi.spyOn(globalThis, 'fetch').mockImplementation(async () => payload(fetch.mock.calls.length > 1));
  render(<Probe/>);
  await act(async () => { await Promise.resolve(); await Promise.resolve(); });
  expect(screen.getByText('closed')).toBeInTheDocument();
  expect(fetch).toHaveBeenCalledTimes(1);
  await act(async () => { await vi.advanceTimersByTimeAsync(15_000); });
  expect(screen.getByText('open')).toBeInTheDocument();
  expect(fetch).toHaveBeenCalledTimes(2);
});
