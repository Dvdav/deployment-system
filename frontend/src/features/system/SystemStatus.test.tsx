import { afterEach, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import SystemStatus from './SystemStatus';

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

it('checks on mount and refreshes once while marking old values', async () => {
  let complete!: (response: Response) => void;
  const fetch = vi.fn()
    .mockResolvedValueOnce(Response.json({ status: 'UP', database: 'UP' }))
    .mockReturnValueOnce(new Promise<Response>(resolve => { complete = resolve; }));
  vi.stubGlobal('fetch', fetch);
  render(<SystemStatus />);
  expect(screen.getByRole('progressbar')).toBeTruthy();
  expect(screen.queryByText('UP')).toBeNull();
  const refresh = await screen.findByRole('button', { name: 'Refresh status' });
  expect(screen.getAllByText('UP')).toHaveLength(2);
  fireEvent.click(refresh);
  fireEvent.click(refresh);
  expect(fetch).toHaveBeenCalledTimes(2);
  expect((refresh as HTMLButtonElement).disabled).toBe(true);
  expect(screen.getByText('Previous check')).toBeTruthy();
  complete(Response.json({ status: 'DOWN', database: 'DOWN' }, { status: 503 }));
  expect(await screen.findByText('DOWN')).toBeTruthy();
  expect(screen.getByText('UP')).toBeTruthy();
  expect(screen.queryByRole('progressbar')).toBeNull();
});

it.each([
  ['network failure', () => Promise.reject(new TypeError()), 'UNREACHABLE'],
  ['invalid JSON', () => Promise.resolve(new Response('oops')), 'Unexpected response from the status API.'],
  ['unexpected HTTP', () => Promise.resolve(Response.json({}, {status: 503})), 'Unexpected response from the status API.'],
])('handles %s', async (_label, reply, expected) => {
  vi.stubGlobal('fetch', vi.fn(reply as () => Promise<Response>));
  render(<SystemStatus />);
  expect(await screen.findByText(expected as string)).toBeTruthy();
  expect(screen.getAllByText('UNKNOWN').length).toBeGreaterThan(0);
  expect(screen.queryByRole('progressbar')).toBeNull();
});

it('finishes checking when the browser deadline expires', async () => {
  const deadline = new AbortController();
  const timer = vi.spyOn(AbortSignal, 'timeout').mockReturnValue(deadline.signal);
  try {
    vi.stubGlobal('fetch', vi.fn((_path, options: RequestInit) =>
      new Promise((_resolve, reject) => {
        options.signal?.addEventListener('abort', () => reject(new DOMException('Timeout', 'AbortError')));
      })));
    render(<SystemStatus />);
    deadline.abort();
    expect(await screen.findByText('Backend status request timed out.')).toBeTruthy();
    expect(screen.getByText('UNKNOWN')).toBeTruthy();
    expect(screen.queryByRole('progressbar')).toBeNull();
  } finally {
    timer.mockRestore();
  }
});
