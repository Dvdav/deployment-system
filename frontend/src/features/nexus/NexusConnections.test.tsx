import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import NexusConnections from './NexusConnections';
import type { Connection, Repository } from './api';

const notVerified = { status: null, checkedAt: null, message: 'Not checked.' };
const a: Connection = { id: 'a', name: 'Alpha', status: 'ACTIVE', url: 'https://first.example', description: null,
  version: '0', diagnostics: notVerified };
const b: Connection = { ...a, id: 'b', name: 'Beta', url: 'https://second.example' };
const repo: Repository = { id: 'repo', name: 'snapshots', type: 'SNAPSHOT', status: 'ACTIVE', diagnostics: notVerified };
const response = (value: unknown, status = 200) => new Response(JSON.stringify(value), { status });
afterEach(() => {
  cleanup();
  sessionStorage.clear();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

it('ignores a late response from the previous connection and filters the selected repositories', async () => {
  let finish!: (value: Response) => void;
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('connections?includeArchived=true')) {
      return response([a, b]);
    }
    if (url.includes('/a/repositories')) {
      return new Promise<Response>(resolve => { finish = resolve; });
    }
    return response([repo]);
  }));
  render(<NexusConnections primaryButton="contained" />);
  fireEvent.click(await screen.findByRole('button', { name: 'Beta' }));
  await screen.findByText('snapshots');
  finish(response([{ ...repo, name: 'old-repo' }]));
  fireEvent.change(screen.getByLabelText('Search repositories'), { target: { value: 'absent' } });
  await screen.findByText('No matching repositories');
  fireEvent.click(screen.getByRole('button', { name: 'Clear repository search' }));
  expect(screen.getByText('snapshots')).toBeTruthy();
  expect(screen.queryByText('old-repo')).toBeNull();
});

it('blocks repeat writes while the outcome is unresolved and keeps entered values after confirmed rejection', async () => {
  let writes = 0;
  let probes = 0;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit) => {
    if (url.includes('/operations/')) {
      return response({ status: ++probes === 1 ? 'PENDING' : 'REJECTED', resourceId: null });
    }
    if (init.method === 'POST') {
      writes++;
      throw new Error('network failure');
    }
    return response([]);
  }));
  render(<NexusConnections primaryButton="contained" />);
  fireEvent.click(screen.getByRole('button', { name: 'Add connection' }));
  fireEvent.change(screen.getByLabelText('Name'), { target: { value: 'Nexus draft' } });
  fireEvent.change(screen.getByLabelText('URL'), { target: { value: a.url } });
  fireEvent.change(screen.getByLabelText('Token Username'), { target: { value: 'fixture-user' } });
  fireEvent.change(screen.getByLabelText('Token Passcode'), { target: { value: 'fixture-passcode' } });
  const save = screen.getByRole('button', { name: 'Save' }) as HTMLButtonElement;
  fireEvent.click(save);
  const resolve = await screen.findByRole('button', { name: 'Check result' });
  await waitFor(() => expect((resolve as HTMLButtonElement).disabled).toBe(false));
  expect(save.disabled).toBe(true);
  expect(sessionStorage.getItem('ds.nexus.pendingOperation')).not.toContain('fixture');
  fireEvent.click(resolve);
  await waitFor(() => expect(save.disabled).toBe(false));
  expect((screen.getByLabelText('Token Passcode') as HTMLInputElement).value).toBe('fixture-passcode');
  expect(writes).toBe(1);
});

it('keeps unsaved token values out of the manual diagnostic request', async () => {
  let checkBody: unknown;
  const fetcher = vi.fn(async (url: string, init: RequestInit) => {
    if (url.endsWith('/check')) {
      checkBody = init.body;
      return response({ status: 'SUCCESS' });
    }
    if (url.endsWith('/a')) {
      return response({ ...a, diagnostics: { status: 'SUCCESS', checkedAt: '2026-12-06T00:00:00Z', message: 'Success.' } });
    }
    if (url.includes('/repositories')) {
      return response([repo]);
    }
    return response([a]);
  });
  vi.stubGlobal('fetch', fetcher);
  render(<NexusConnections primaryButton="contained" />);
  fireEvent.click(await screen.findByRole('button', { name: 'Replace Token' }));
  const token = screen.getByLabelText('Token Passcode') as HTMLInputElement;
  fireEvent.change(token, { target: { value: 'unsaved' } });
  fireEvent.click(screen.getByRole('button', { name: 'Check Alpha · Not verified' }));
  await screen.findByRole('button', { name: 'Check Alpha · Verified' });
  expect(token.value).toBe('unsaved');
  expect(checkBody).toBeUndefined();
  expect(fetcher.mock.calls.filter(([, request]) => request?.method === 'POST')).toHaveLength(1);
});
