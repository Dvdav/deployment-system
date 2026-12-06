import { useEffect, useRef, useState } from 'react';
import { Alert, Button, Checkbox, CircularProgress, FormControlLabel, Skeleton, TextField } from '@mui/material';
import { api, Environment, Group, groupName, groups, Host, Hosts, orderPayload, Problem } from './api';
import './environments.css';

type Draft = { kind: 'create'; text: string } | { kind: 'rename' | 'host'; id: string; text: string };
type Result = Partial<Environment> & { host?: Host };
type Pending = { id: string; done: (value: Result) => void };

const deploymentRules: Record<Group, string> = {
  DEVELOPMENT: 'SNAPSHOT and RELEASE artifacts are allowed.',
  TESTING: 'Only RELEASE artifacts are allowed.',
  PRODUCTION: 'Only READY releases with an ACTIVE manifest can deploy, subject to all required checks.',
};

function confirmRestore(row: Environment) {
  return window.confirm('Restore ' + row.name + ' in ' + groupName[row.environmentGroup]
    + '? Its saved links and settings may be outdated.');
}

export default function Environments({ primaryButton = 'contained' }: { primaryButton?: 'contained' | 'outlined' }) {
  const [rows, setRows] = useState<Environment[]>([]);
  const [selected, select] = useState('');
  const [archived, showArchived] = useState(false);
  const [listState, listStatus] = useState('loading');
  const [snapshot, setSnapshot] = useState<(Hosts & { id: string }) | null>(null);
  const [hostError, setHostError] = useState('');
  const [revision, refreshHosts] = useState(0);
  const [search, setSearch] = useState('');
  const [draft, setDraft] = useState<Draft | null>(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [pending, setPending] = useState<Pending | null>(null);
  const [highlight, setHighlight] = useState('');
  const sequence = useRef(0);
  const locked = useRef(false);
  const operationKey = 'ds.environment.pending';
  const visible = rows.filter(r => archived || r.status === 'ACTIVE');
  const current = visible.find(r => r.id === selected);
  const hosts = snapshot?.id === selected ? snapshot : null;
  const disabled = busy || !!pending;
  const hostDraftUnavailable = draft?.kind === 'host' && (current?.id !== draft.id || current.status !== 'ACTIVE');

  async function load(preferred?: string) {
    const token = ++sequence.current;
    try {
      const list = await api<Environment[]>('?includeArchived=true');
      if (sequence.current !== token) {
        return;
      }
      setRows(list);
      select(old => {
        const candidate = preferred ?? old;
        return list.some(r => r.id === candidate && (archived || r.status === 'ACTIVE')) ? candidate
          : list.find(r => r.status === 'ACTIVE')?.id ?? '';
      });
      listStatus('');
      refreshHosts(n => n + 1);
    } catch (e) {
      if (sequence.current === token) {
        listStatus(String(e));
      }
    }
  }

  useEffect(() => {
    void load();
    const id = sessionStorage.getItem(operationKey);
    if (id) {
      setPending({ id, done: () => setDraft(null) });
    }
    return () => { sequence.current++; };
  }, []);

  useEffect(() => {
    let live = true;
    setSnapshot(null);
    setHostError('');
    if (selected) {
      api<Hosts>('/' + selected + '/hosts').then(value => {
        if (live) {
          setSnapshot({ ...value, id: selected });
        }
      }).catch(e => {
        if (live) {
          setHostError(String(e));
        }
      });
    }
    return () => { live = false; };
  }, [selected, revision]);

  useEffect(() => { setSearch(''); setHighlight(''); }, [selected]);
  useEffect(() => {
    if (!highlight || !hosts) {
      return;
    }
    document.getElementById('host-' + highlight)?.scrollIntoView({ block: 'nearest' });
    const timer = setTimeout(() => setHighlight(''), 2400);
    return () => clearTimeout(timer);
  }, [highlight, hosts]);
  useEffect(() => {
    const warn = (event: BeforeUnloadEvent) => {
      if (draft || disabled) {
        event.preventDefault();
      }
    };
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [draft, disabled]);

  function leave() {
    if (disabled || (draft && !window.confirm('Discard your unfinished edit?'))) {
      return false;
    }
    setDraft(null); setError(''); return true;
  }
  function begin(value: Draft) {
    if (!leave()) {
      return;
    }
    if (value.kind === 'host') {
      setSearch('');
    }
    setDraft(value);
  }
  async function resolve(operation: Pending) {
    try {
      const receipt = await api<{ status: number; response: string }>('/operations/' + operation.id + '/resolve', 'POST');
      const result = receipt.status ? JSON.parse(receipt.response) as Result : undefined;
      if (result) {
        operation.done(result);
        setError('');
      } else {
        setError('Change was not saved. You can try again.');
      }
      setPending(null); sessionStorage.removeItem(operationKey);
      await load(result?.status === 'ARCHIVED' ? undefined : result?.id);
    } catch {
      setPending(operation);
      setError('The result is unknown. Check the result before continuing.');
    }
  }
  async function write(path: string, method: string, body: unknown, done: (result: Result) => void) {
    if (locked.current || pending) {
      return;
    }
    locked.current = true; setBusy(true); setError('');
    const operation = { id: crypto.randomUUID(), done };
    sessionStorage.setItem(operationKey, operation.id);
    try {
      const result = await api<Result>(path, method, body, operation.id);
      sessionStorage.removeItem(operationKey);
      done(result);
      await load(result.status === 'ARCHIVED' ? undefined : result.id);
    } catch (e) {
      if (e instanceof Problem) {
        sessionStorage.removeItem(operationKey);
        setError(e.message);
        await load();
        if (e.archivedEnvironment && confirmRestore(e.archivedEnvironment)) {
          locked.current = false;
          await restore(e.archivedEnvironment);
        }
      } else {
        await resolve(operation);
      }
    } finally { locked.current = false; setBusy(false); }
  }
  function restore(row: Environment) {
    return write('/' + row.id + '/restore', 'POST', { expectedVersion: row.version }, value => {
      setDraft(null);
      if (value.id) {
        select(value.id);
      }
    });
  }
  function save() {
    if (!draft || disabled) {
      return;
    }
    const name = draft.text.trim();
    if (draft.kind !== 'host' && !/^[\p{L}\p{Nd} _-]{1,15}$/u.test(name)) {
      setError('Use 1 to 15 letters, digits, spaces, hyphens or underscores.');
      return;
    }
    if (draft.kind === 'create') {
      void write('', 'POST', { name }, () => setDraft(null));
    }
    if (draft.kind === 'rename' && current && current.id === draft.id) {
      void write('/' + current.id, 'PATCH', { name, expectedVersion: current.version }, () => setDraft(null));
    }
    if (draft.kind === 'host' && !hostDraftUnavailable && hosts?.id === draft.id) {
      const expectedVersion = Number(hosts.version);
      if (!Number.isSafeInteger(expectedVersion)) {
        setError('The host list version exceeds the supported integer range.');
        return;
      }
      void write('/' + draft.id + '/hosts', 'POST', { name, expectedVersion }, result => {
        setDraft(null); setSearch(''); setHighlight(result.host?.id ?? '');
      });
    }
  }
  function editor(label: string) {
    const message = hostDraftUnavailable
      ? 'The original environment is unavailable for editing. Press Escape to discard this draft.'
      : error;
    return <TextField autoFocus size="small" fullWidth label={label} value={draft?.text ?? ''} disabled={disabled}
      error={!!message} helperText={message || undefined} onChange={event => {
        setDraft(draft && { ...draft, text: event.target.value }); setError('');
      }} onKeyDown={event => {
        if (event.key === 'Enter' && !event.nativeEvent.isComposing) {
          event.preventDefault();
          save();
        }
        if (event.key === 'Escape' && !disabled) {
          setDraft(null);
          setError('');
        }
      }} />;
  }
  function drop(id: string, group: Group, before?: string) {
    const row = rows.find(r => r.id === id && r.status === 'ACTIVE');
    if (!row || id === before || !leave()) {
      return;
    }
    if (group !== row.environmentGroup && !window.confirm(
      'Move ' + row.name + ' from ' + groupName[row.environmentGroup] + ' to ' + groupName[group] + '?\n\n'
      + groupName[row.environmentGroup] + ': ' + deploymentRules[row.environmentGroup] + '\n'
      + groupName[group] + ': ' + deploymentRules[group]
    )) {
      return;
    }
    void write('/order', 'PUT', orderPayload(rows, row, group, before), () => {});
  }

  return <section className="environments"><h1>Environments</h1>
    {busy && <CircularProgress size={20} aria-label="Saving" />}
    {error && (!draft || pending) && <Alert severity="warning">{error}</Alert>}
    {pending && <Button disabled={busy} onClick={() => void resolve(pending)}>Check result</Button>}
    {listState === 'loading' ? <Skeleton height={160}/> : listState ? <Alert severity="error">{listState}
      <Button onClick={() => void load()}>Retry</Button></Alert> :
    <div className="environment-columns"><aside>
      <FormControlLabel label="Show archived" control={<Checkbox checked={archived} disabled={disabled} onChange={e => {
        if (!leave()) {
          return;
        }
        showArchived(e.target.checked);
        if (!e.target.checked && current?.status === 'ARCHIVED') {
          select(rows.find(r => r.status === 'ACTIVE')?.id ?? '');
        }
      }}/>}/>
      {groups.map(group => <section key={group} aria-label={groupName[group]} className="environment-group"
        onDragOver={e => e.preventDefault()} onDrop={e => { e.preventDefault(); drop(e.dataTransfer.getData('text/plain'), group); }}>
        <h2>{groupName[group]}</h2>
        {visible.filter(r => r.environmentGroup === group).map(row => <div key={row.id}
          className={'environment-row ' + (row.status === 'ARCHIVED' ? 'archived ' : '') + (selected === row.id ? 'selected' : '')}
          draggable={row.status === 'ACTIVE' && !disabled && !draft}
          onDragStart={e => e.dataTransfer.setData('text/plain', row.id)}
          onDrop={e => { e.preventDefault(); e.stopPropagation(); drop(e.dataTransfer.getData('text/plain'), group, row.id); }}>
          {draft?.kind === 'rename' && draft.id === row.id ? editor('Environment name') :
          <button className="row-name" disabled={disabled} aria-pressed={selected === row.id}
            onClick={() => {
              if (row.id !== selected && leave()) {
                select(row.id);
              }
            }}
            onDoubleClick={() => {
              if (row.status === 'ACTIVE') {
                begin({ kind: 'rename', id: row.id, text: row.name });
              }
            }}>{row.name}</button>}
          <button className="row-action" disabled={disabled} aria-label={(row.status === 'ACTIVE' ? 'Archive ' : 'Restore ') + row.name}
            onClick={() => {
              if (!leave()) {
                return;
              }
              if (row.status === 'ARCHIVED') {
                if (confirmRestore(row)) {
                  void restore(row);
                }
              } else if (window.confirm('Archive ' + row.name + '?')) {
                void write('/' + row.id + '?expectedVersion=' + row.version, 'DELETE', undefined, () => {
                  if (selected === row.id) {
                    const active = rows.filter(r => r.status === 'ACTIVE');
                    const index = active.findIndex(r => r.id === row.id);
                    select((active[index + 1] ?? active[index - 1])?.id ?? '');
                  }
                });
              }
            }}>{row.status === 'ACTIVE' ? '🗑︎' : '↶'}</button>
        </div>)}
        {group === 'DEVELOPMENT' && draft?.kind === 'create' && editor('Environment name')}
      </section>)}
      <Button className="add-environment" variant="outlined" disabled={disabled} onClick={() => begin({ kind: 'create', text: '' })}>Add Environment</Button>
    </aside><section className="environment-hosts"><h2>{current?.name ?? 'Select an environment'}</h2>
      {current && <TextField size="small" disabled={disabled} label="Search servers" value={search} onChange={e => setSearch(e.target.value)}/>}
      {search && <Button onClick={() => setSearch('')}>Clear</Button>}
      {current && (hostError ? <Alert severity="error">{hostError}<Button onClick={() => refreshHosts(n => n + 1)}>Retry</Button></Alert> :
        !hosts ? <Skeleton height={70}/> : <>
        {hosts.hosts.filter(h => h.name.includes(search.toLowerCase())).map(host => <div id={'host-' + host.id} key={host.id}
          className={'host-row ' + (highlight === host.id ? 'highlight' : '')}><span>{host.name}</span>
          <input disabled aria-label={'Reserved field for ' + host.name}/>
          {current.status === 'ACTIVE' && <button className="row-action" disabled={disabled} aria-label={'Remove ' + host.name}
            onClick={() => {
              if (leave() && window.confirm('Remove this server from ' + current.name + '?')) {
                void write('/' + current.id + '/hosts/' + host.id + '?expectedVersion=' + hosts.version, 'DELETE', undefined, () => {});
              }
            }}>🗑︎</button>}
        </div>)}
        {!hosts.hosts.some(h => h.name.includes(search.toLowerCase())) && <p>{hosts.hosts.length ? 'No matching servers' : 'No servers configured'}</p>}
      </>)}
      {draft?.kind === 'host' && editor('Server name')}
      <Button className="add-server" variant={primaryButton} disabled={disabled || !hosts || current?.status !== 'ACTIVE'}
        onClick={() => {
          if (current) {
            begin({ kind: 'host', id: current.id, text: '' });
          }
        }}>Add Server</Button>
    </section></div>}
  </section>;
}
