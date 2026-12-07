import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import JenkinsConnections from './JenkinsConnections';
import type { Connection, JobView, TypeConfirmation } from './api';

const diagnostics = { status: 'SUCCESS', errorCode: null, checkedAt: null } as const;
const a: Connection = { id: 'a', name: 'Alpha', active: true, url: 'https://first.example', description: null, version: '0', diagnostics };
const b: Connection = { ...a, id: 'b', name: 'Beta', url: 'https://second.example' };
const row: JobView = { displayName: 'Deploy', job: {
  id: 'job', externalId: 'Team/Deploy', type: 'PIPELINE', detectedType: null, active: true, version: '0', diagnostics,
} };
const response = (value: unknown, status = 200) => new Response(JSON.stringify(value), { status });
afterEach(() => {
  cleanup();
  sessionStorage.clear();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

it('keeps the selected Jenkins job list when the previous connection replies late', async () => {
  let finish!: (value: Response) => void;
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('connections?includeArchived=true')) {
      return response([a, b]);
    }
    if (url.includes('/a/jobs')) {
      return new Promise<Response>(resolve => { finish = resolve; });
    }
    return response([row]);
  }));
  render(<JenkinsConnections primaryButton="contained" />);
  fireEvent.click(await screen.findByRole('button', { name: 'Beta' }));
  await screen.findByText('Deploy');
  finish(response([{ ...row, displayName: 'Old job' }]));
  fireEvent.change(screen.getByLabelText('Search job paths'), { target: { value: 'absent' } });
  await screen.findByText('No matching jobs');
  fireEvent.click(screen.getByRole('button', { name: 'Clear job search' }));
  expect(screen.getByText('Deploy')).toBeTruthy();
  expect(screen.queryByText('Old job')).toBeNull();
});

it('shows a type warning separately and sends the verified confirmation only after the user confirms', async () => {
  const confirm: TypeConfirmation = { jobId: row.job.id, version: '0', previousType: 'PIPELINE', detectedType: 'MULTIBRANCH' };
  const writes: unknown[] = [];
  let applied = false;
  const fetcher = vi.fn(async (url: string, init: RequestInit) => {
    if (url.endsWith('/confirm-type')) {
      const value = JSON.parse(String(init.body));
      writes.push(value);
      if (value.detectedType !== 'MULTIBRANCH') {
        return response({ code: 'TYPE_CONFIRMATION_REQUIRED', detail: 'Confirm the type change.', confirmation: confirm }, 409);
      }
      applied = true;
      return response({ id: row.job.id });
    }
    if (url.includes('/jobs')) {
      return response([{ ...row, job: { ...row.job, type: applied ? 'MULTIBRANCH' : 'PIPELINE',
        detectedType: applied ? null : 'MULTIBRANCH' } }]);
    }
    return response([a]);
  });
  vi.stubGlobal('fetch', fetcher);
  render(<JenkinsConnections primaryButton="contained" />);
  await screen.findByRole('button', { name: 'Check Deploy · Verified' });
  expect(screen.getByText('Pipeline → Multibranch Pipeline. Confirmation required.')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Review type change' }));
  const dialog = await screen.findByRole('dialog');
  expect(within(dialog).getByText(/from Pipeline to Multibranch Pipeline/)).toBeTruthy();
  expect(writes).toEqual([{}]);
  fireEvent.click(within(dialog).getByRole('button', { name: 'Confirm' }));
  await waitFor(() => expect(writes).toEqual([{}, confirm]));
  await waitFor(() => expect(screen.queryByText(/Confirmation required/)).toBeNull());
});

it('retains the token only in the open form while a save receipt is unresolved', async () => {
  let probes = 0;
  let writes = 0;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit) => {
    if (url.includes('/operations/')) {
      return response({ status: ++probes === 1 ? 'PENDING' : 'REJECTED', resourceId: null });
    }
    if (init.method === 'POST') {
      writes++;
      throw new Error('connection lost');
    }
    return response([]);
  }));
  render(<JenkinsConnections primaryButton="contained" />);
  fireEvent.click(screen.getByRole('button', { name: 'Add connection' }));
  fireEvent.change(screen.getByLabelText('Name'), { target: { value: 'My draft' } });
  fireEvent.change(screen.getByLabelText('URL'), { target: { value: a.url } });
  fireEvent.change(screen.getByLabelText('Jenkins username'), { target: { value: 'fixture-user' } });
  fireEvent.change(screen.getByLabelText('API token'), { target: { value: 'fixture-token' } });
  fireEvent.change(screen.getByLabelText('Job paths'), { target: { value: 'Team/Deploy' } });
  const save = screen.getByRole('button', { name: 'Save' }) as HTMLButtonElement;
  fireEvent.click(save);
  const resolve = await screen.findByRole('button', { name: 'Check result' });
  await waitFor(() => expect((resolve as HTMLButtonElement).disabled).toBe(false));
  expect(save.disabled).toBe(true);
  expect(sessionStorage.getItem('ds.jenkins.pendingOperation')).not.toContain('fixture');
  fireEvent.click(resolve);
  await waitFor(() => expect(save.disabled).toBe(false));
  expect((screen.getByLabelText('API token') as HTMLInputElement).value).toBe('fixture-token');
  expect(writes).toBe(1);
});
