import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import Environments from './Environments';
import { Environment } from './api';

const first: Environment = { id: 'a', name: 'Alpha', environmentGroup: 'DEVELOPMENT', status: 'ACTIVE', sortOrder: 0, version: '0' };
const second: Environment = { ...first, id: 'b', name: 'Beta', sortOrder: 1 };
const response = (data: unknown) => new Response(JSON.stringify(data));
afterEach(() => { cleanup(); sessionStorage.clear(); vi.unstubAllGlobals(); vi.restoreAllMocks(); });

it('ignores a late response from the previously selected environment', async () => {
  let finish!: (value: Response) => void;
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('includeArchived=true')) {
      return response([first, second]);
    }
    if (url.endsWith('/a/hosts')) {
      return new Promise<Response>(resolve => { finish = resolve; });
    }
    return response({version:'0', hosts:[{id:'current',name:'current-host'}]});
  }));
  render(<Environments/>);
  fireEvent.click(await screen.findByRole('button', {name:'Beta'}));
  await screen.findByText('current-host');
  finish(response({version:'5', hosts:[{id:'late', name:'old-host'}]}));
  await waitFor(() => expect(screen.queryByText('old-host')).toBeNull());
  expect(screen.getByText('current-host')).toBeTruthy();
});

it('blocks repeat writes while resolution is offline and retains the draft after confirmed rollback', async () => {
  let probes = 0;
  let writes = 0;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit) => {
    if (url.includes('/operations/')) {
      if (++probes === 1) {
        throw new Error('offline');
      }
      return response({status:0,response:''});
    }
    if (init.method === 'POST') {
      writes++;
      throw new Error('connection lost');
    }
    return response([]);
  }));
  render(<Environments/>);
  fireEvent.click(await screen.findByRole('button', {name:'Add Environment'}));
  const field = screen.getByRole('textbox', {name:'Environment name'}) as HTMLInputElement;
  fireEvent.change(field, {target:{value:'draft'}});
  fireEvent.keyDown(field, {key:'Enter'});
  const check = await screen.findByRole('button', {name:'Check result'});
  expect(field.disabled).toBe(true);
  fireEvent.click(check);
  await waitFor(() => expect(field.disabled).toBe(false));
  expect(field.value).toBe('draft');
  expect(writes).toBe(1);
});

it('keeps the host draft bound to its original environment when that environment is archived', async () => {
  let archived = false;
  const writes: { url: string; body: unknown }[] = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit) => {
    if (init.method === 'POST') {
      writes.push({url, body: JSON.parse(String(init.body))});
      archived = true;
      return new Response(JSON.stringify({code: 'VERSION_CONFLICT', detail: 'Environment has changed.'}), {status: 409});
    }
    if (url.endsWith('includeArchived=true')) {
      return response(archived ? [{...second, version: '1'}, {...first, status: 'ARCHIVED', version: '1'}] : [first, second]);
    }
    return response({version: archived ? '1' : '0', hosts: []});
  }));
  render(<Environments/>);
  await screen.findByText('No servers configured');
  fireEvent.click(screen.getByRole('button', {name:'Add Server'}));
  const field = screen.getByRole('textbox', {name:'Server name'}) as HTMLInputElement;
  fireEvent.change(field, {target:{value:'alpha-host'}});
  fireEvent.keyDown(field, {key:'Enter'});

  await screen.findByRole('heading', {name:'Beta'});
  await screen.findByText('No servers configured');
  await waitFor(() => expect(field.disabled).toBe(false));
  expect(field.value).toBe('alpha-host');
  expect(screen.getByText(/The original environment is unavailable for editing/)).toBeTruthy();
  fireEvent.keyDown(field, {key:'Enter'});
  expect(writes).toEqual([{url: '/api/environments/a/hosts', body: {name:'alpha-host', expectedVersion:0}}]);
  fireEvent.keyDown(field, {key:'Escape'});
  expect(screen.queryByRole('textbox', {name:'Server name'})).toBeNull();
});

it('shows both groups and their deployment rules before a move across groups', async () => {
  const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
  const fetcher = vi.fn(async (url: string) => response(url.endsWith('includeArchived=true') ? [first] : {version:'0', hosts:[]}));
  vi.stubGlobal('fetch', fetcher);
  render(<Environments/>);
  const target = await screen.findByRole('region', {name:'Test'});
  const source = screen.getByRole('region', {name:'Development'});
  const dataTransfer = {setData: vi.fn(), getData: () => first.id};
  fireEvent.dragStart(within(source).getByRole('button', {name:'Alpha'}).parentElement!, {dataTransfer});
  fireEvent.drop(target, {dataTransfer});

  expect(confirm).toHaveBeenCalledWith(
    'Move Alpha from Development to Test?\n\nDevelopment: SNAPSHOT and RELEASE artifacts are allowed.\nTest: Only RELEASE artifacts are allowed.',
  );
  expect(fetcher.mock.calls.every(([url]) => !url.endsWith('/order'))).toBe(true);
});
