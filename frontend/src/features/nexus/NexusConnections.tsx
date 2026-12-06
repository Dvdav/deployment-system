import { useEffect, useRef, useState } from 'react';
import {
  Alert, Box, Button, Checkbox, CircularProgress, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel,
  IconButton, InputAdornment, List, ListItem, MenuItem, Skeleton, Stack, TextField, Tooltip, Typography,
} from '@mui/material';
import { useLeaveWarning } from '../../shared/ui/useLeaveWarning';
import CheckIndicator from './CheckIndicator';
import { Connection, nexusApi, NexusProblem, Receipt, Repository, RepositoryType, visibleProblem } from './api';
import './nexus.css';

type ConnectionDraft = {
  kind: 'create' | 'edit'; name: string; url: string; description: string;
  replace: boolean; username: string; passcode: string;
  owner?: string; baseline?: Connection;
};
type Draft = ConnectionDraft | { kind: 'repository'; owner: string; name: string; type: RepositoryType };
type Operation = { id: string; kind: 'create' | 'edit' | 'register' | 'archiveConnection' | 'archiveRepository'; next?: string };
type Confirmation = { title: string; text: string; rows?: string[]; perform: () => void };
type RepositoryLoad = { id: string; state: 'loading' } | { id: string; state: 'ready'; rows: Repository[] }
  | { id: string; state: 'error'; error: NexusProblem };
type FieldErrors = Record<string, string>;

const pendingKey = 'ds.nexus.pendingOperation';
const emptyDraft: ConnectionDraft = {
  kind: 'create', name: '', url: '', description: '', replace: true, username: '', passcode: '',
};

function readPending(): Operation | null {
  try {
    const value = sessionStorage.getItem(pendingKey);
    return value ? JSON.parse(value) : null;
  } catch {
    return null;
  }
}

function persistPending(value: Operation | null) {
  try {
    if (value) {
      sessionStorage.setItem(pendingKey, JSON.stringify(value));
    } else {
      sessionStorage.removeItem(pendingKey);
    }
  } catch {
    // Recovery remains available on the current page if browser storage is disabled.
  }
}

function editDraft(connection: Connection, replace: boolean): ConnectionDraft {
  return { ...emptyDraft, kind: 'edit', name: connection.name, url: connection.url,
    description: connection.description ?? '', replace, owner: connection.id, baseline: connection };
}

function validate(draft: Draft): FieldErrors {
  const issues: FieldErrors = {};
  if (!draft.name.trim()) {
    issues[draft.kind === 'repository' ? 'repositoryName' : 'name'] = 'Enter a name.';
  }
  if (draft.kind === 'create') {
    try {
      const url = new URL(draft.url.trim());
      const local = url.protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname);
      if ((!local && url.protocol !== 'https:') || url.username || url.password || /[?#]/.test(draft.url)) {
        throw new Error();
      }
    } catch {
      issues.url = 'Enter an allowed HTTPS URL without credentials, query, or fragment.';
    }
  }
  if (draft.kind !== 'repository' && draft.replace) {
    if (!draft.username.trim() || /[:\x00-\x1f\x7f]/.test(draft.username)) {
      issues.username = 'Enter a Token Username without colons or control characters.';
    }
    if (!draft.passcode.trim() || /[\x00-\x1f\x7f]/.test(draft.passcode)) {
      issues.passcode = 'Enter a valid Token Passcode.';
    }
  }
  return issues;
}

function ProblemAlert({ problem, retry }: { problem: NexusProblem; retry?: () => void }) {
  return <Alert severity="error" action={retry && <Button onClick={retry}>Retry</Button>}>
    {problem.message}
    {problem.dependencies.length > 0 && <ul>
      {problem.dependencies.map(reference => <li key={reference.type + reference.id}>{reference.name} ({reference.type})</li>)}
    </ul>}
    {problem.correlationId && <Typography display="block" variant="caption">Reference {problem.correlationId}</Typography>}
  </Alert>;
}

function RowAction({ name, restore, reason, action }: { name: string; restore?: boolean; reason?: string; action: () => void }) {
  return <Tooltip title={reason ?? (restore ? 'Restore' : 'Archive')}>
    <span className="nexus-row-action" tabIndex={reason ? 0 : undefined}>
      <IconButton size="small" disabled={!!reason} aria-label={(restore ? 'Restore ' : 'Archive ') + name} onClick={action}>
        {restore ? '↶' : <Box component="span" className="nexus-trash" aria-hidden="true" />}
      </IconButton>
    </span>
  </Tooltip>;
}

export default function NexusConnections({ primaryButton }: { primaryButton: 'outlined' | 'contained' }) {
  const [connections, setConnections] = useState<Connection[] | null>(null);
  const [listError, setListError] = useState<NexusProblem | null>(null);
  const [archives, setArchives] = useState(false);
  const [selected, setSelected] = useState('');
  const [repositories, setRepositories] = useState<RepositoryLoad | null>(null);
  const [repoRevision, reloadRepositories] = useState(0);
  const [search, setSearch] = useState('');
  const [draft, setDraft] = useState<Draft | null>(null);
  const [errors, setErrors] = useState<FieldErrors>({});
  const [problem, setProblem] = useState<NexusProblem | null>(null);
  const [confirmation, setConfirmation] = useState<Confirmation | null>(null);
  const [pending, setPending] = useState(readPending);
  const [busy, setBusy] = useState(false);
  const [checking, setChecking] = useState<Set<string>>(new Set());
  const [blocked, setBlocked] = useState<Record<string, string>>({});
  const [highlight, setHighlight] = useState('');
  const listSequence = useRef(0);
  const repositorySequence = useRef(0);
  const writing = useRef(false);
  const activeChecks = useRef(new Set<string>());
  const archivesRef = useRef(archives);
  const visible = connections?.filter(connection => archives || connection.status === 'ACTIVE') ?? [];
  const current = visible.find(connection => connection.id === selected);
  const currentRepositories = repositories?.id === current?.id ? repositories : null;
  const repoRows = currentRepositories?.state === 'ready'
    ? currentRepositories.rows.filter(repository => archives || repository.status === 'ACTIVE') : [];
  const filtered = repoRows.filter(repository => repository.name.toLowerCase().includes(search.trim().toLowerCase()));
  const active = current?.status === 'ACTIVE';
  const unavailable = busy || !!pending;
  const draftUnavailable = !!draft && draft.kind !== 'create' && (!active || draft.owner !== current?.id);

  useLeaveWarning(!!draft || busy || !!pending);

  async function loadConnections(preferred?: string) {
    const request = ++listSequence.current;
    setListError(null);
    try {
      const rows = await nexusApi<Connection[]>('?includeArchived=true');
      if (request !== listSequence.current) {
        return;
      }
      setConnections(rows);
      setSelected(old => {
        const candidate = rows.find(row => row.id === (preferred ?? old));
        if (candidate && (candidate.status === 'ACTIVE' || archivesRef.current)) {
          return candidate.id;
        }
        return rows.find(row => row.status === 'ACTIVE')?.id ?? '';
      });
      return rows;
    } catch (error) {
      if (request === listSequence.current) {
        setListError(visibleProblem(error, 'Could not load Nexus connections.'));
      }
    }
  }

  useEffect(() => {
    void loadConnections();
    return () => { listSequence.current++; };
  }, []);

  useEffect(() => {
    const request = ++repositorySequence.current;
    if (selected) {
      setRepositories({ id: selected, state: 'loading' });
      nexusApi<Repository[]>('/' + selected + '/repositories?includeArchived=true').then(rows => {
        if (request === repositorySequence.current) {
          setRepositories({ id: selected, state: 'ready', rows });
        }
      }).catch(error => {
        if (request === repositorySequence.current) {
          setRepositories({ id: selected, state: 'error', error: visibleProblem(error, 'Could not load Nexus repositories.') });
        }
      });
    }
    return () => { repositorySequence.current++; };
  }, [selected, repoRevision]);

  useEffect(() => {
    setSearch('');
    setBlocked({});
  }, [selected]);

  useEffect(() => {
    if (!highlight) {
      return;
    }
    const timer = window.setTimeout(() => setHighlight(''), 2400);
    return () => window.clearTimeout(timer);
  }, [highlight]);

  useEffect(() => {
    if (!draft || unavailable) {
      return;
    }
    const escape = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !confirmation && !event.defaultPrevented) {
        resetDraft();
      }
    };
    window.addEventListener('keydown', escape);
    return () => window.removeEventListener('keydown', escape);
  }, [draft, unavailable, confirmation]);

  function resetDraft() {
    setDraft(null);
    setProblem(null);
    setErrors({});
  }

  function discard() {
    if (unavailable || (draft && !window.confirm('Discard your unsaved changes?'))) {
      return false;
    }
    resetDraft();
    return true;
  }

  function begin(next: Draft) {
    if (discard()) {
      setDraft(next);
    }
  }

  function change<Field extends keyof ConnectionDraft>(field: Field, value: ConnectionDraft[Field], errorField = String(field)) {
    if (draft?.kind === 'repository' && field === 'name' && typeof value === 'string') {
      setDraft({ ...draft, name: value });
    } else if (draft && draft.kind !== 'repository') {
      setDraft({ ...draft, [field]: value });
    }
    setErrors(previous => ({ ...previous, [errorField]: '' }));
  }

  async function handleCommitted(operation: Operation, resourceId?: string | null) {
    persistPending(null);
    setPending(null);
    resetDraft();
    if (resourceId && (operation.kind === 'create' || operation.kind === 'register')) {
      setHighlight(resourceId);
      setSearch('');
    }
    if (operation.kind === 'create' || operation.kind === 'edit' || operation.kind === 'archiveConnection') {
      await loadConnections(operation.kind === 'create' ? resourceId ?? undefined : operation.next);
    }
    if (operation.kind !== 'create') {
      reloadRepositories(version => version + 1);
    }
  }

  async function resolve(operation: Operation) {
    try {
      const result = await nexusApi<Receipt>('/operations/' + operation.id + '/resolve', 'POST');
      if (result.status === 'COMMITTED') {
        await handleCommitted(operation, result.resourceId);
      } else if (result.status === 'REJECTED') {
        persistPending(null);
        setPending(null);
        void loadConnections();
        reloadRepositories(version => version + 1);
        setProblem(new NexusProblem('OPERATION_REJECTED', 'The previous change was not saved. Review your input before saving again.'));
      }
    } catch {
      // Keep the operation blocked until its authoritative receipt is available.
    }
  }

  async function write(kind: Operation['kind'], path: string, method: string, body?: unknown, next?: string, target?: string) {
    if (writing.current || pending) {
      return;
    }
    const operation = { id: crypto.randomUUID(), kind, next };
    writing.current = true;
    setBusy(true);
    setProblem(null);
    persistPending(operation);
    try {
      const result = await nexusApi<Connection | Repository | undefined>(path, method, body, operation.id);
      await handleCommitted(operation, result?.id);
    } catch (error) {
      if (!(error instanceof NexusProblem) || error.code === 'OPERATION_EXISTS' || error.code === 'INTERNAL_ERROR') {
        setPending(operation);
        await resolve(operation);
      } else {
        persistPending(null);
        setProblem(error);
        const field = error.field ?? ({
          NEXUS_URL_EXISTS: 'url', NEXUS_NAME_EXISTS: 'name', NEXUS_REPOSITORY_EXISTS: 'repositoryName',
          NEXUS_AUTHENTICATION_FAILED: 'passcode',
        } as Record<string, string>)[error.code];
        if (field) {
          setErrors(previous => ({ ...previous, [field]: error.message }));
        }
        if (error.code === 'VERSION_CONFLICT' || error.code === 'REPOSITORY_LIST_CHANGED' || error.code === 'NEXUS_INACTIVE') {
          const latest = await loadConnections();
          reloadRepositories(version => version + 1);
          if (error.code === 'VERSION_CONFLICT' && latest) {
            setDraft(previous => {
              if (previous?.kind !== 'edit' || !previous.baseline) {
                return previous;
              }
              const fresh = latest.find(row => row.id === previous.owner && row.status === 'ACTIVE');
              if (!fresh) {
                return previous;
              }
              const unchangedName = previous.name === previous.baseline.name;
              const unchangedDescription = previous.description === (previous.baseline.description ?? '');
              return { ...previous, baseline: fresh, name: unchangedName ? fresh.name : previous.name,
                description: unchangedDescription ? fresh.description ?? '' : previous.description };
            });
          }
        }
        if (error.code === 'ACTIVE_DEPENDENCIES' && target) {
          setBlocked(previous => ({ ...previous, [target]: error.message }));
        }
      }
    } finally {
      writing.current = false;
      setBusy(false);
    }
  }

  function save() {
    if (!draft || unavailable || draftUnavailable) {
      return;
    }
    const issues = validate(draft);
    setErrors(issues);
    if (Object.keys(issues).length) {
      return;
    }
    if (draft.kind === 'repository' && active && current) {
      void write('register', '/' + current.id + '/repositories', 'POST', { name: draft.name, type: draft.type });
    } else if (draft.kind !== 'repository') {
      const token = draft.replace ? { username: draft.username, passcode: draft.passcode } : undefined;
      const fields = { name: draft.name, description: draft.description, token };
      if (draft.kind === 'create') {
        void write('create', '', 'POST', { ...fields, url: draft.url });
      } else if (active && current && draft.baseline) {
        void write('edit', '/' + current.id, 'PATCH', { ...fields, expectedVersion: draft.baseline.version });
      }
    }
  }

  async function check(path: string, connection: Connection, repository?: Repository) {
    const id = repository?.id ?? connection.id;
    if (activeChecks.current.has(id)) {
      return;
    }
    activeChecks.current.add(id);
    setChecking(new Set(activeChecks.current));
    const request = repositorySequence.current;
    try {
      await nexusApi(path + '/check', 'POST');
      if (repository) {
        const rows = await nexusApi<Repository[]>('/' + connection.id + '/repositories?includeArchived=true');
        if (request === repositorySequence.current) {
          const checked = rows.find(row => row.id === id);
          if (checked) {
            setRepositories(old => old?.state === 'ready' && old.id === connection.id
              ? { ...old, rows: old.rows.map(row => row.id === id ? { ...row, diagnostics: checked.diagnostics } : row) } : old);
          }
        }
      } else {
        const checked = await nexusApi<Connection>('/' + id);
        setConnections(rows => rows?.map(row => row.id === id && row.version === checked.version
          ? { ...row, diagnostics: checked.diagnostics } : row) ?? null);
      }
    } catch (error) {
      setProblem(visibleProblem(error, 'Could not complete the Nexus check.'));
    } finally {
      activeChecks.current.delete(id);
      setChecking(new Set(activeChecks.current));
    }
  }

  async function askArchiveConnection(connection: Connection) {
    if (writing.current || !discard()) {
      return;
    }
    writing.current = true;
    setBusy(true);
    try {
      const affected = await nexusApi<Repository[]>('/' + connection.id + '/repositories');
      const available = visible.filter(row => row.status === 'ACTIVE');
      const index = available.findIndex(row => row.id === connection.id);
      const next = selected === connection.id ? (available[index + 1] ?? available[index - 1])?.id : selected;
      setConfirmation({
        title: 'Archive ' + connection.name + '?',
        text: affected.length ? 'These registered repositories will also be archived.' : 'This connection has no active repositories.',
        rows: affected.map(row => row.name),
        perform: () => void write('archiveConnection', '/' + connection.id, 'DELETE',
          { expectedVersion: connection.version, repositoryIds: affected.map(row => row.id) }, next ?? '', connection.id),
      });
    } catch (error) {
      setProblem(visibleProblem(error, 'Could not load the repositories affected by archiving.'));
    } finally {
      writing.current = false;
      setBusy(false);
    }
  }

  function confirmRepository(connection: Connection, repository: Repository) {
    if (!discard()) {
      return;
    }
    const path = '/' + connection.id + '/repositories';
    if (repository.status === 'ACTIVE') {
      setConfirmation({
        title: 'Archive ' + repository.name + '?',
        text: 'Archiving affects its registration in Deployment System.',
        perform: () => void write('archiveRepository', path + '/' + repository.id, 'DELETE', undefined, undefined, repository.id),
      });
    } else {
      setConfirmation({
        title: 'Restore ' + repository.name + '?',
        text: 'Deployment System will verify that the repository is accessible before restoring its registration.',
        perform: () => void write('register', path, 'POST', { name: repository.name, type: repository.type }),
      });
    }
  }

  function fieldIssue(field: string) {
    return { error: !!errors[field], helperText: errors[field] };
  }

  const saveActions = <Stack direction="row" spacing={1}>
    <Button variant={primaryButton} onClick={save} disabled={unavailable || draftUnavailable}
      startIcon={busy && <CircularProgress size={15} />}>Save</Button>
    <Button disabled={unavailable} onClick={resetDraft}>Cancel</Button>
  </Stack>;

  return <Stack className="nexus" spacing={2.5}>
    <Typography component="h1" variant="h4" fontWeight={750}>Nexus connections</Typography>
    {problem && <ProblemAlert problem={problem} />}
    {problem?.code === 'VERSION_CONFLICT' && draft?.kind === 'edit' && draft.baseline && !draftUnavailable
      && <Alert severity="info">Current saved name: {draft.baseline.name}
        <Typography variant="body2">Current saved description: {draft.baseline.description || 'None'}</Typography>
      </Alert>}
    {draftUnavailable && <Alert severity="warning" action={<Button onClick={resetDraft}>Discard draft</Button>}>
      The connection for this draft is no longer available for editing.
    </Alert>}
    {pending && <Alert severity="warning" action={<Button disabled={busy} onClick={async () => {
      if (writing.current) {
        return;
      }
      writing.current = true;
      setBusy(true);
      try {
        await resolve(pending);
      } finally {
        setBusy(false);
        writing.current = false;
      }
    }}>Check result</Button>}>The result of the last change is unknown. Check its result before making another change.</Alert>}
    <Box className="nexus-columns">
      <Stack component="aside" spacing={1.5} aria-label="Nexus connections">
        <Button variant={primaryButton} disabled={unavailable} onClick={() => begin({ ...emptyDraft })}>Add connection</Button>
        <FormControlLabel label="Show archived" control={<Checkbox checked={archives} onChange={event => {
          const show = event.target.checked;
          if (!show && current?.status === 'INACTIVE') {
            if (!discard()) {
              return;
            }
            setSelected(connections?.find(row => row.status === 'ACTIVE')?.id ?? '');
          }
          archivesRef.current = show;
          setArchives(show);
        }} />} />
        {listError && <ProblemAlert problem={listError} retry={() => void loadConnections()} />}
        {!connections && !listError && <Skeleton variant="rounded" height={95} aria-label="Loading connections" />}
        {connections && visible.length === 0 && <Typography color="text.secondary">No Nexus connections configured</Typography>}
        <List disablePadding>
          {visible.map(connection => <ListItem disablePadding key={connection.id}
            className={'nexus-row' + (current?.id === connection.id && draft?.kind !== 'create' ? ' selected' : '')
              + (connection.status === 'INACTIVE' ? ' archived' : '') + (highlight === connection.id ? ' highlight' : '')}>
            <CheckIndicator name={connection.name} diagnostics={connection.diagnostics} pending={checking.has(connection.id)}
              check={connection.status === 'ACTIVE' ? () => void check('/' + connection.id, connection) : undefined} />
            <Button className="nexus-row-label" color="inherit"
              aria-current={current?.id === connection.id && draft?.kind !== 'create' ? 'true' : undefined}
              onClick={() => {
                if ((connection.id !== selected || draft?.kind === 'create') && discard()) {
                  setSelected(connection.id);
                }
              }}>{connection.name}</Button>
            {connection.status === 'ACTIVE' && <RowAction name={connection.name}
              reason={blocked[connection.id] ?? (unavailable ? 'A change is pending.' : undefined)}
              action={() => void askArchiveConnection(connection)} />}
          </ListItem>)}
        </List>
      </Stack>
      <Stack component="section" spacing={2} aria-label="Connection details">
        {draft?.kind === 'create' || current ? <>
          <Typography component="h2" variant="h6">{draft?.kind === 'create' ? 'Add connection' : current?.name}</Typography>
          {draft && draft.kind !== 'repository' && !draftUnavailable ? <Stack spacing={2}>
            <TextField autoFocus label="Name" value={draft.name} disabled={unavailable}
              onChange={event => change('name', event.target.value)} slotProps={{ htmlInput: { maxLength: 150 } }} {...fieldIssue('name')} />
            <TextField label="URL" value={draft.url} disabled={unavailable} placeholder="https://nexus.example.com"
              onChange={event => change('url', event.target.value)}
              slotProps={{ htmlInput: { maxLength: 2048, readOnly: draft.kind === 'edit' } }} {...fieldIssue('url')} />
            <TextField label="Description" value={draft.description} disabled={unavailable} multiline minRows={2}
              onChange={event => change('description', event.target.value)}
              slotProps={{ htmlInput: { maxLength: 2000 } }} {...fieldIssue('description')} />
            {draft.replace ? <>
              <TextField label="Token Username" value={draft.username} type="password" autoComplete="new-password" disabled={unavailable}
                onChange={event => change('username', event.target.value)} slotProps={{ htmlInput: { maxLength: 4096 } }} {...fieldIssue('username')} />
              <TextField label="Token Passcode" value={draft.passcode} type="password" autoComplete="new-password" disabled={unavailable}
                onChange={event => change('passcode', event.target.value)} slotProps={{ htmlInput: { maxLength: 4096 } }} {...fieldIssue('passcode')} />
            </> : <Box><Button disabled={unavailable} onClick={() => change('replace', true)}>Replace Token</Button></Box>}
            {saveActions}
          </Stack> : current && <Stack spacing={1.5}>
            <TextField label="URL" value={current.url} slotProps={{ htmlInput: { readOnly: true } }} />
            {current.description && <Typography sx={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{current.description}</Typography>}
            {active && <Stack direction="row" spacing={1}>
              <Button disabled={unavailable} onClick={() => begin(editDraft(current, false))}>Edit connection</Button>
              <Button disabled={unavailable} onClick={() => begin(editDraft(current, true))}>Replace Token</Button>
            </Stack>}
          </Stack>}
        </> : !listError && connections && <Typography color="text.secondary">Select a Nexus connection</Typography>}
        {!connections && !listError && <Skeleton variant="rounded" height={130} aria-label="Loading details" />}
        {draft?.kind !== 'create' && <Stack spacing={1.5}>
          <Stack direction="row" alignItems="center" justifyContent="space-between">
            <Typography component="h2" variant="h6">Repositories</Typography>
            <Tooltip title={!active ? 'Select an active Nexus connection.' : unavailable ? 'A change is pending.' : ''}>
              <span tabIndex={!active ? 0 : undefined}>
                <Button variant={primaryButton} disabled={!active || unavailable || draft?.kind === 'repository'}
                  onClick={() => current && begin({ kind: 'repository', owner: current.id, name: '', type: 'RELEASE' })}>Add repository</Button>
              </span>
            </Tooltip>
          </Stack>
          {draft?.kind === 'repository' && !draftUnavailable && <Stack spacing={1.5}>
            <TextField autoFocus label="Repository name" value={draft.name} disabled={unavailable || !active}
              onChange={event => change('name', event.target.value, 'repositoryName')}
              slotProps={{ htmlInput: { maxLength: 255 } }} {...fieldIssue('repositoryName')} />
            <TextField select label="Classification" value={draft.type} disabled={unavailable || !active}
              onChange={event => setDraft({ ...draft, type: event.target.value as RepositoryType })} {...fieldIssue('type')}>
              <MenuItem value="RELEASE">RELEASE</MenuItem><MenuItem value="SNAPSHOT">SNAPSHOT</MenuItem>
            </TextField>
            {saveActions}
          </Stack>}
          {current && (currentRepositories?.state === 'ready' ? <>
            <TextField size="small" label="Search repositories" value={search} onChange={event => setSearch(event.target.value)}
              slotProps={{ input: { endAdornment: search && <InputAdornment position="end">
                <IconButton aria-label="Clear repository search" onClick={() => setSearch('')}>×</IconButton>
              </InputAdornment> } }} />
            {filtered.length === 0 && <Typography color="text.secondary">
              {repoRows.length === 0 ? 'No repositories configured' : 'No matching repositories'}
            </Typography>}
            <List disablePadding>
              {filtered.map(repository => {
                const restored = repository.status === 'INACTIVE';
                const duplicate = restored && repoRows.some(row => row.status === 'ACTIVE' && row.name === repository.name);
                return <ListItem disablePadding className={'nexus-row' + (restored ? ' archived' : '')
                  + (highlight === repository.id ? ' highlight' : '')} key={repository.id}>
                  <CheckIndicator name={repository.name} diagnostics={repository.diagnostics} pending={checking.has(repository.id)}
                    check={active && !restored ? () => void check('/' + current.id + '/repositories/' + repository.id, current, repository) : undefined} />
                  <Typography className="nexus-repository-name">{repository.name}</Typography>
                  <Typography variant="caption" color="text.secondary">{repository.type}</Typography>
                  {active && <RowAction name={repository.name} restore={restored}
                    reason={blocked[repository.id] ?? (unavailable ? 'A change is pending.' : duplicate ? 'An active repository already uses this name.' : undefined)}
                    action={() => confirmRepository(current, repository)} />}
                </ListItem>;
              })}
            </List>
          </> : currentRepositories?.state === 'error'
            ? <ProblemAlert problem={currentRepositories.error} retry={() => reloadRepositories(value => value + 1)} />
            : <Skeleton variant="rounded" height={84} aria-label="Loading repositories" />)}
        </Stack>}
      </Stack>
    </Box>
    <Dialog open={!!confirmation} onClose={() => setConfirmation(null)}>
      <DialogTitle>{confirmation?.title}</DialogTitle>
      <DialogContent>
        <Typography>{confirmation?.text}</Typography>
        {confirmation?.rows && confirmation.rows.length > 0 && <ul>{confirmation.rows.map(name => <li key={name}>{name}</li>)}</ul>}
      </DialogContent>
      <DialogActions>
        <Button autoFocus onClick={() => setConfirmation(null)}>Cancel</Button>
        <Button color="warning" variant={primaryButton} onClick={() => {
          setConfirmation(null);
          confirmation?.perform();
        }}>Confirm</Button>
      </DialogActions>
    </Dialog>
  </Stack>;
}
