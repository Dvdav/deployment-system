import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import Environments from './Environments';
import { Environment } from './api';

const first: Environment = { id: 'a', name: 'Alpha', environmentGroup: 'DEVELOPMENT', status: 'ACTIVE', sortOrder: 0, version: '0' };
const second: Environment = { ...first, id: 'b', name: 'Beta', sortOrder: 1 };
const response = (data: unknown) => new Response(JSON.stringify(data));
afterEach(() => { cleanup(); sessionStorage.clear(); vi.unstubAllGlobals(); });

it('ignores a late response from the previously selected environment', async () => {
  let finish!: (value: Response) => void;
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('includeArchived=true')) return response([first, second]);
    if (url.endsWith('/a/hosts')) return new Promise<Response>(resolve => { finish = resolve; });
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
      if (++probes === 1) throw new Error('offline');
      return response({status:0,response:''});
    }
    if (init.method === 'POST') { writes++; throw new Error('connection lost'); }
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
