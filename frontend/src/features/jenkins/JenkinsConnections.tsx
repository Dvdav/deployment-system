import { useEffect, useRef, useState } from 'react';
import { Alert, Box, Button, Checkbox, CircularProgress, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel,
  IconButton, InputAdornment, List, ListItem, Skeleton, Stack, TextField, Tooltip, Typography } from '@mui/material';
import { IntegrationProblem, type Receipt, visibleProblem } from '../../shared/api/integration';
import CheckIndicator from '../../shared/ui/CheckIndicator';
import { ProblemAlert, RowAction } from '../../shared/ui/IntegrationControls';
import { useLeaveWarning } from '../../shared/ui/useLeaveWarning';
import { type Connection, diagnosticMessage, jenkinsApi, type JobView, jobTypeLabel, type SyncResult, type TypeConfirmation } from './api';
import '../../shared/ui/integration-catalog.css';

type ConnectionDraft = {
  kind: 'create' | 'edit'; name: string; url: string; description: string; username: string; apiToken: string;
  replace: boolean; jobPaths: string; baseline?: Connection;
};
type Draft = ConnectionDraft | { kind: 'job'; owner: string; fullPath: string };
type Mutation = { id: string; kind: 'create' | 'edit' | 'archiveConnection' | 'register' | 'archiveJob' | 'changeType';
  next?: string; target?: string };
type Request = Omit<Mutation, 'id'> & { path: string; method: string; body?: object };
type DialogDetails = { title: string; text: string; items?: string[]; request: Request };
type JobList = { owner: string; state: 'loading' } | { owner: string; state: 'error'; error: IntegrationProblem }
  | { owner: string; state: 'loaded'; entries: JobView[] };

const pendingKey = 'ds.jenkins.pendingOperation';
const all = '?includeArchived=true';
const empty: ConnectionDraft = {
  kind: 'create', name: '', url: '', description: '', username: '', apiToken: '', replace: true, jobPaths: '',
};

function storedPending(): Mutation | null {
  try {
    const value = sessionStorage.getItem(pendingKey);
    return value ? JSON.parse(value) : null;
  } catch {
    return null;
  }
}

function persistPending(value: Mutation | null) {
  try {
    if (value) {
      sessionStorage.setItem(pendingKey, JSON.stringify(value));
    } else {
      sessionStorage.removeItem(pendingKey);
    }
  } catch {
    // Recovery remains available in the active page.
  }
}

function validate(draft: Draft): Record<string, string> {
  const issues: Record<string, string> = {};
  const validPath = (value: string) => value.length <= 1024 && value.split('/').every(part =>
    part.trim() && part !== '.' && part !== '..' && !/[\x00-\x1f\x7f]/.test(part));
  if (draft.kind === 'job') {
    if (!validPath(draft.fullPath.trim())) {
      issues.fullPath = 'Enter a valid path, such as Team/Deploy.';
    }
    return issues;
  }
  if (!draft.name.trim()) {
    issues.name = 'Enter a name.';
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
    const paths = splitPaths(draft.jobPaths);
    if (!paths.length || paths.length > 25 || new Set(paths).size !== paths.length || !paths.every(validPath)) {
      issues.jobPaths = 'Enter one to 25 unique job paths, one per line.';
    }
  }
  if (draft.replace) {
    if (!draft.username.trim() || /[:\x00-\x1f\x7f]/.test(draft.username)) {
      issues.username = 'Enter a Jenkins username without colons or control characters.';
    }
    if (!draft.apiToken.trim() || /[\x00-\x1f\x7f]/.test(draft.apiToken)) {
      issues.apiToken = 'Enter a valid Jenkins API token.';
    }
  }
  return issues;
}

function splitPaths(value: string) {
  return value.split(/\r?\n/).map(line => line.trim()).filter(Boolean);
}

function fieldFor(error: IntegrationProblem, kind: Mutation['kind']) {
  switch (error.code) {
    case 'JENKINS_URL_EXISTS': return 'url';
    case 'JENKINS_NAME_EXISTS': return 'name';
    case 'JENKINS_AUTHENTICATION_FAILED': return kind === 'create' || kind === 'edit' ? 'apiToken' : undefined;
    case 'JENKINS_JOB_NOT_FOUND':
    case 'JENKINS_UNSUPPORTED_JOB':
    case 'JENKINS_CONTRACT_UNAVAILABLE':
    case 'EXTERNAL_JOB_EXISTS': return kind === 'create' ? 'jobPaths' : kind === 'register' ? 'fullPath' : undefined;
    default: return error.field;
  }
}

export default function JenkinsConnections({ primaryButton }: { primaryButton: 'outlined' | 'contained' }) {
  const [connections, setConnections] = useState<Connection[] | null>(null);
  const [listError, setListError] = useState<IntegrationProblem | null>(null);
  const [selection, select] = useState('');
  const [showArchived, setShowArchived] = useState(false);
  const archivesRef = useRef(false);
  const [jobList, setJobList] = useState<JobList | null>(null);
  const [jobsRevision, reloadJobs] = useState(0);
  const [search, setSearch] = useState('');
  const [draft, setDraft] = useState<Draft | null>(null);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [problem, setProblem] = useState<IntegrationProblem | null>(null);
  const [notice, setNotice] = useState<{ failed: boolean; text: string[] } | null>(null);
  const [dialog, setDialog] = useState<DialogDetails | null>(null);
  const [pending, setPending] = useState(storedPending);
  const [busy, setBusy] = useState(false);
  const [reading, setReading] = useState<Set<string>>(new Set());
  const [blocked, setBlocked] = useState<Record<string, string>>({});
  const [highlight, setHighlight] = useState<string | null>(null);
  const listSequence = useRef(0);
  const jobSequence = useRef(0);
  const writing = useRef(false);
  const actions = useRef(new Set<string>());

  const visible = connections?.filter(connection => showArchived || connection.active) ?? [];
  const selected = visible.find(connection => connection.id === selection);
  const currentJobs = jobList?.owner === selection ? jobList : null;
  const jobRows = currentJobs?.state === 'loaded' ? currentJobs.entries.filter(row => showArchived || row.job.active) : [];
  const foundJobs = jobRows.filter(row => row.job.externalId.toLowerCase().includes(search.trim().toLowerCase()));
  const activeJobs = jobRows.filter(row => row.job.active).length;
  const disabled = busy || !!pending;
  const owner = draft?.kind === 'job' ? draft.owner : draft?.baseline?.id;
  const orphaned = !!owner && (owner !== selected?.id || !selected.active);

  useLeaveWarning(!!draft || disabled);

  async function loadConnections(preferred?: string) {
    const generation = ++listSequence.current;
    setListError(null);
    try {
      const rows = await jenkinsApi<Connection[]>(all);
      if (generation !== listSequence.current) {
        return undefined;
      }
      setConnections(rows);
      select(current => rows.find(row => row.id === (preferred ?? current) && (row.active || archivesRef.current))?.id
        ?? rows.find(row => row.active)?.id ?? '');
      return rows;
    } catch (error) {
      if (generation === listSequence.current) {
        setListError(visibleProblem(error, 'Could not load Jenkins connections.'));
      }
    }
  }

  useEffect(() => {
    void loadConnections();
    return () => { listSequence.current++; };
  }, []);

  useEffect(() => {
    const generation = ++jobSequence.current;
    if (selection) {
      setJobList({ owner: selection, state: 'loading' });
      jenkinsApi<JobView[]>('/' + selection + '/jobs' + all).then(entries => {
        if (generation === jobSequence.current) {
          setJobList({ owner: selection, state: 'loaded', entries });
        }
      }).catch(error => {
        if (generation === jobSequence.current) {
          setJobList({ owner: selection, state: 'error', error: visibleProblem(error, 'Could not load Jenkins jobs.') });
        }
      });
    }
    return () => { jobSequence.current++; };
  }, [selection, jobsRevision]);

  useEffect(() => {
    setSearch('');
    setNotice(null);
  }, [selection]);

  useEffect(() => {
    if (!draft || disabled || dialog) {
      return;
    }
    function escape(event: KeyboardEvent) {
      if (event.key === 'Escape' && !event.defaultPrevented) {
        clearDraft();
      }
    }
    window.addEventListener('keydown', escape);
    return () => window.removeEventListener('keydown', escape);
  }, [draft, disabled, dialog]);

  useEffect(() => {
    if (!highlight) {
      return;
    }
    const timer = window.setTimeout(() => setHighlight(null), 2400);
    return () => window.clearTimeout(timer);
  }, [highlight]);

  function clearDraft() {
    setDraft(null);
    setProblem(null);
    setErrors({});
  }

  function discard() {
    if (disabled || (draft && !window.confirm('Discard your unsaved changes?'))) {
      return false;
    }
    clearDraft();
    return true;
  }

  function construct(value: Draft) {
    if (discard()) {
      setDraft(value);
    }
  }

  function edit(connection: Connection, replace: boolean) {
    construct({ ...empty, kind: 'edit', name: connection.name, description: connection.description ?? '',
      url: connection.url, baseline: connection, replace });
  }

  async function onCommitted(operation: Mutation, resourceId?: string | null) {
    setPending(null);
    persistPending(null);
    clearDraft();
    if (resourceId && ['create', 'register', 'changeType'].includes(operation.kind)) {
      setHighlight(resourceId);
      setSearch('');
    }
    if (['create', 'edit', 'archiveConnection'].includes(operation.kind)) {
      await loadConnections(operation.kind === 'create' ? resourceId ?? undefined : operation.next);
    }
    reloadJobs(revision => revision + 1);
  }

  async function resolve(operation: Mutation) {
    try {
      const receipt = await jenkinsApi<Receipt>('/operations/' + operation.id + '/resolve', 'POST');
      if (receipt.status === 'COMMITTED') {
        await onCommitted(operation, receipt.resourceId);
      } else if (receipt.status === 'REJECTED') {
        setPending(null);
        persistPending(null);
        setProblem(new IntegrationProblem('OPERATION_REJECTED', 'The previous change was not saved. Review the current data before saving again.'));
        await loadConnections();
        reloadJobs(revision => revision + 1);
      }
    } catch {
      // Additional writes stay blocked while the outcome is unresolved.
    }
  }

  function confirmation(issue: IntegrationProblem, request: Request) {
    const preview = issue.confirmation as TypeConfirmation;
    const restore = issue.code === 'RESTORE_CONFIRMATION_REQUIRED';
    const modified = preview.previousType !== preview.detectedType;
    const message = modified
      ? 'Jenkins reports a change from ' + jobTypeLabel[preview.previousType] + ' to ' + jobTypeLabel[preview.detectedType]
        + '. The registered job keeps its UUID and contract history.'
      : 'Jenkins will verify access again before restoring this archived job.';
    setDialog({ title: restore ? 'Restore archived job?' : 'Confirm Jenkins job type change?', text: message,
      request: { ...request, body: restore ? { ...request.body, confirmation: preview } : preview } });
  }

  async function write(request: Request) {
    if (writing.current || pending) {
      return;
    }
    const operation: Mutation = { id: crypto.randomUUID(), kind: request.kind, next: request.next, target: request.target };
    writing.current = true;
    setBusy(true);
    setNotice(null);
    setProblem(null);
    persistPending(operation);
    try {
      const value = await jenkinsApi<{ id: string } | undefined>(request.path, request.method, request.body, operation.id);
      await onCommitted(operation, value?.id);
    } catch (error) {
      if (!(error instanceof IntegrationProblem) || error.code === 'OPERATION_EXISTS' || error.code === 'INTERNAL_ERROR') {
        setPending(operation);
        await resolve(operation);
      } else {
        persistPending(null);
        if (error.confirmation && (error.code === 'RESTORE_CONFIRMATION_REQUIRED' || error.code === 'TYPE_CONFIRMATION_REQUIRED')) {
          confirmation(error, request);
          return;
        }
        setProblem(error);
        const field = fieldFor(error, operation.kind);
        if (field) {
          setErrors(previous => ({ ...previous, [field]: error.message }));
        }
        if (operation.target && error.code === 'ACTIVE_DEPENDENCIES') {
          setBlocked(previous => ({ ...previous, [operation.target!]: error.message }));
        }
        if (['VERSION_CONFLICT', 'JOB_LIST_CHANGED', 'EXTERNAL_JOB_INACTIVE', 'LAST_ACTIVE_JOB'].includes(error.code)) {
          const latest = await loadConnections();
          reloadJobs(revision => revision + 1);
          if (error.code === 'VERSION_CONFLICT' && latest) {
            setDraft(previous => {
              if (previous?.kind !== 'edit' || !previous.baseline) {
                return previous;
              }
              const fresh = latest.find(row => row.id === previous.baseline?.id && row.active);
              if (!fresh) {
                return previous;
              }
              return { ...previous, baseline: fresh,
                name: previous.name === previous.baseline.name ? fresh.name : previous.name,
                description: previous.description === (previous.baseline.description ?? '') ? fresh.description ?? '' : previous.description };
            });
          }
        }
      }
    } finally {
      writing.current = false;
      setBusy(false);
    }
  }

  function save() {
    if (!draft || disabled || orphaned) {
      return;
    }
    const issues = validate(draft);
    setErrors(issues);
    if (Object.keys(issues).length) {
      return;
    }
    if (draft.kind === 'job') {
      void write({ kind: 'register', method: 'POST', path: '/' + draft.owner + '/jobs', body: { fullPath: draft.fullPath } });
      return;
    }
    const values = { name: draft.name, description: draft.description,
      token: draft.replace ? { username: draft.username, apiToken: draft.apiToken } : undefined };
    if (draft.kind === 'create') {
      void write({ kind: 'create', method: 'POST', path: '',
        body: { ...values, url: draft.url, jobPaths: splitPaths(draft.jobPaths) } });
    } else if (draft.baseline) {
      void write({ kind: 'edit', method: 'PATCH', path: '/' + draft.baseline.id,
        body: { ...values, expectedVersion: draft.baseline.version } });
    }
  }

  async function activity(connection: Connection, job?: JobView, sync = false) {
    const entityId = job?.job.id ?? connection.id;
    if (actions.current.has(entityId)) {
      return;
    }
    actions.current.add(entityId);
    setReading(new Set(actions.current));
    const generation = jobSequence.current;
    const path = '/' + connection.id + (job ? '/jobs/' + job.job.id : '');
    try {
      if (sync) {
        const result = await jenkinsApi<SyncResult>(path + '/sync', 'POST');
        if (generation === jobSequence.current) {
          setNotice({ failed: result.scopes.some(scope => !!scope.errorCode),
            text: result.scopes.map(scope => (scope.branch ? scope.branch + ' · ' : '') + scope.message)
              .concat(result.scopes.length ? [] : ['This Multibranch Pipeline has no previously synchronized branches.']) });
        }
      } else {
        await jenkinsApi(path + '/check', 'POST');
      }
    } catch (error) {
      if (!job || generation === jobSequence.current) {
        setProblem(visibleProblem(error, sync ? 'The synchronization result is unavailable. Check the job before retrying.'
          : 'Could not complete the Jenkins check.'));
      }
    } finally {
      try {
        if (job && generation === jobSequence.current) {
          const rows = await jenkinsApi<JobView[]>('/' + connection.id + '/jobs' + all);
          const fresh = rows.find(row => row.job.id === entityId);
          if (fresh && generation === jobSequence.current) {
            setJobList(old => old?.state === 'loaded' && old.owner === connection.id
              ? { ...old, entries: old.entries.map(row => row.job.id === entityId && row.job.version === fresh.job.version
                ? { ...row, job: { ...row.job, diagnostics: fresh.job.diagnostics, detectedType: fresh.job.detectedType } } : row) } : old);
          }
        } else if (!job) {
          const fresh = await jenkinsApi<Connection>(path);
          setConnections(rows => rows?.map(row => row.id === fresh.id && row.version === fresh.version
            ? { ...row, diagnostics: fresh.diagnostics } : row) ?? null);
        }
      } catch (error) {
        if (!job || generation === jobSequence.current) {
          setProblem(visibleProblem(error, 'The latest Jenkins diagnostic could not be read.'));
        }
      } finally {
        actions.current.delete(entityId);
        setReading(new Set(actions.current));
      }
    }
  }

  async function archive(connection: Connection) {
    if (writing.current || !discard()) {
      return;
    }
    writing.current = true;
    setBusy(true);
    try {
      const affected = await jenkinsApi<JobView[]>('/' + connection.id + '/jobs');
      const available = visible.filter(row => row.active);
      const index = available.findIndex(row => row.id === connection.id);
      const next = selection === connection.id ? (available[index + 1] ?? available[index - 1])?.id ?? '' : selection;
      setDialog({ title: 'Archive ' + connection.name + '?', text: 'These registered jobs will also be archived.',
        items: affected.map(row => row.job.externalId),
        request: { kind: 'archiveConnection', method: 'DELETE', path: '/' + connection.id, next, target: connection.id,
          body: { expectedVersion: connection.version, jobIds: affected.map(row => row.job.id) } } });
    } catch (error) {
      setProblem(visibleProblem(error, 'Could not load the jobs affected by archiving.'));
    } finally {
      writing.current = false;
      setBusy(false);
    }
  }

  function actOnJob(connection: Connection, row: JobView, changeType = false) {
    if (!discard()) {
      return;
    }
    const path = '/' + connection.id + '/jobs';
    const { job } = row;
    if (changeType) {
      void write({ kind: 'changeType', method: 'POST', path: path + '/' + job.id + '/confirm-type', body: {}, target: job.id });
    } else if (!job.active) {
      void write({ kind: 'register', method: 'POST', path, body: { fullPath: job.externalId }, target: job.id });
    } else {
      setDialog({ title: 'Archive ' + row.displayName + '?', text: 'This will archive its registration in Deployment System.',
        request: { kind: 'archiveJob', method: 'DELETE', path: path + '/' + job.id, body: { expectedVersion: job.version }, target: job.id } });
    }
  }

  function errorFor(field: string) {
    return { error: !!errors[field], helperText: errors[field] };
  }

  function change(field: keyof ConnectionDraft | 'fullPath', value: string) {
    if (draft) {
      setDraft({ ...draft, [field]: value });
      setErrors(previous => ({ ...previous, [field]: '' }));
    }
  }

  const saveActions = <Stack direction="row" spacing={1}>
    <Button variant={primaryButton} disabled={disabled || orphaned} onClick={save}
      startIcon={busy && <CircularProgress size={15} />}>Save</Button>
    <Button disabled={disabled} onClick={clearDraft}>Cancel</Button>
  </Stack>;

  return <Stack className="integration-catalog" spacing={2.5}>
    <Typography component="h1" variant="h4" fontWeight={750}>Jenkins connections</Typography>
    {problem && <ProblemAlert problem={problem} />}
    {problem?.code === 'VERSION_CONFLICT' && draft?.kind === 'edit' && draft.baseline && !orphaned
      && <Alert severity="info">Current saved name: {draft.baseline.name}
        <Typography variant="body2">Current saved description: {draft.baseline.description || 'None'}</Typography>
      </Alert>}
    {orphaned && <Alert severity="warning" action={<Button onClick={clearDraft}>Discard draft</Button>}>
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
        writing.current = false;
        setBusy(false);
      }
    }}>Check result</Button>}>The result of the last change is unknown. Check it before making another change.</Alert>}
    <Box className="integration-columns">
      <Stack component="aside" spacing={1.5} aria-label="Jenkins connections">
        <Button variant={primaryButton} disabled={disabled} onClick={() => construct({ ...empty })}>Add connection</Button>
        <FormControlLabel label="Show archived" control={<Checkbox checked={showArchived} onChange={event => {
          const show = event.target.checked;
          if (!show && selected && !selected.active) {
            if (!discard()) {
              return;
            }
            select(connections?.find(row => row.active)?.id ?? '');
          }
          archivesRef.current = show;
          setShowArchived(show);
        }} />} />
        {listError && <ProblemAlert problem={listError} retry={() => void loadConnections()} />}
        {!connections && !listError && <Skeleton variant="rounded" height={95} aria-label="Loading connections" />}
        {connections && !visible.length && <Typography color="text.secondary">No Jenkins connections configured</Typography>}
        <List disablePadding>
          {visible.map(connection => <ListItem disablePadding key={connection.id}
            className={'integration-row' + (connection.id === selection && draft?.kind !== 'create' ? ' selected' : '')
              + (!connection.active ? ' archived' : '') + (highlight === connection.id ? ' highlight' : '')}>
            <CheckIndicator name={connection.name} diagnostics={diagnosticMessage(connection.diagnostics)}
              pending={reading.has(connection.id)} check={connection.active ? () => void activity(connection) : undefined} />
            <Button className="integration-row-label" color="inherit"
              aria-current={connection.id === selection && draft?.kind !== 'create' ? 'true' : undefined} onClick={() => {
                if ((connection.id !== selection || draft?.kind === 'create') && discard()) {
                  select(connection.id);
                }
              }}>{connection.name}</Button>
            {connection.active && <RowAction name={connection.name} reason={blocked[connection.id] ?? (disabled ? 'A change is pending.' : undefined)}
              action={() => void archive(connection)} />}
          </ListItem>)}
        </List>
      </Stack>
      <Stack component="section" spacing={2} aria-label="Connection details">
        {draft?.kind === 'create' || selected ? <Typography component="h2" variant="h6">
          {draft?.kind === 'create' ? 'Add connection' : selected?.name}
        </Typography> : connections && <Typography color="text.secondary">Select a Jenkins connection</Typography>}
        {!connections && !listError && <Skeleton variant="rounded" height={130} aria-label="Loading details" />}
        {draft && draft.kind !== 'job' && !orphaned ? <Stack spacing={2}>
          <TextField autoFocus label="Name" value={draft.name} disabled={disabled} onChange={event => change('name', event.target.value)}
            slotProps={{ htmlInput: { maxLength: 150 } }} {...errorFor('name')} />
          <TextField label="URL" value={draft.url} disabled={disabled} onChange={event => change('url', event.target.value)}
            slotProps={{ htmlInput: { maxLength: 2048, readOnly: draft.kind === 'edit' } }} {...errorFor('url')} />
          <TextField label="Description" value={draft.description} multiline minRows={2} disabled={disabled}
            slotProps={{ htmlInput: { maxLength: 2000 } }} onChange={event => change('description', event.target.value)} />
          {draft.replace ? <>
            <TextField label="Jenkins username" value={draft.username} autoComplete="new-password" disabled={disabled}
              slotProps={{ htmlInput: { maxLength: 4096 } }} onChange={event => change('username', event.target.value)} {...errorFor('username')} />
            <TextField label="API token" value={draft.apiToken} type="password" autoComplete="new-password" disabled={disabled}
              slotProps={{ htmlInput: { maxLength: 4096 } }} onChange={event => change('apiToken', event.target.value)} {...errorFor('apiToken')} />
          </> : <Box><Button disabled={disabled} onClick={() => setDraft({ ...draft, replace: true })}>Replace API token</Button></Box>}
          {draft.kind === 'create' && <TextField label="Job paths" value={draft.jobPaths} disabled={disabled} multiline minRows={2}
            placeholder="Team/Deploy" onChange={event => change('jobPaths', event.target.value)}
            {...errorFor('jobPaths')} helperText={errors.jobPaths || 'Enter one full job path per line.'} />}
          {saveActions}
        </Stack> : selected && <Stack spacing={1.5}>
          <TextField label="URL" value={selected.url} slotProps={{ htmlInput: { readOnly: true } }} />
          {selected.description && <Typography sx={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{selected.description}</Typography>}
          {selected.active && <Stack direction="row" spacing={1}>
            <Button disabled={disabled} onClick={() => edit(selected, false)}>Edit connection</Button>
            <Button disabled={disabled} onClick={() => edit(selected, true)}>Replace API token</Button>
          </Stack>}
        </Stack>}
        {draft?.kind !== 'create' && <Stack spacing={1.5}>
          <Stack direction="row" alignItems="center" justifyContent="space-between">
            <Typography component="h2" variant="h6">Jobs</Typography>
            <Tooltip title={!selected?.active ? 'Select an active Jenkins connection.' : disabled ? 'A change is pending.' : ''}>
              <span tabIndex={!selected?.active ? 0 : undefined}><Button variant={primaryButton}
                disabled={!selected?.active || disabled || draft?.kind === 'job'}
                onClick={() => selected && construct({ kind: 'job', owner: selected.id, fullPath: '' })}>Add job</Button></span>
            </Tooltip>
          </Stack>
          {draft?.kind === 'job' && !orphaned && <Stack spacing={1.5}>
            <TextField autoFocus label="Job full path" value={draft.fullPath} disabled={disabled} placeholder="Team/Deploy"
              onChange={event => change('fullPath', event.target.value)} {...errorFor('fullPath')} />
            {saveActions}
          </Stack>}
          {notice && <Alert severity={notice.failed ? 'warning' : 'success'}>
            {notice.text.map((line, index) => <Typography key={index} variant="body2">{line}</Typography>)}
          </Alert>}
          {selected && (currentJobs?.state === 'error'
            ? <ProblemAlert problem={currentJobs.error} retry={() => reloadJobs(revision => revision + 1)} />
            : currentJobs?.state !== 'loaded' ? <Skeleton variant="rounded" height={84} aria-label="Loading jobs" /> : <>
              <TextField size="small" label="Search job paths" value={search} onChange={event => setSearch(event.target.value)}
                slotProps={{ input: { endAdornment: search && <InputAdornment position="end">
                  <IconButton aria-label="Clear job search" onClick={() => setSearch('')}>×</IconButton>
                </InputAdornment> } }} />
              {!foundJobs.length && <Typography color="text.secondary">{jobRows.length ? 'No matching jobs' : 'No jobs configured'}</Typography>}
              <List disablePadding>
                {foundJobs.map(row => {
                  const { job } = row;
                  const available = selected.active && job.active;
                  const working = reading.has(job.id);
                  const last = available && activeJobs === 1;
                  return <Box component="li" key={job.id} sx={{ listStyle: 'none' }}>
                    <ListItem component="div" disablePadding className={'integration-row' + (!job.active ? ' archived' : '')
                      + (highlight === job.id ? ' highlight' : '')}>
                      <CheckIndicator name={row.displayName} diagnostics={diagnosticMessage(job.diagnostics)}
                        pending={working} check={available ? () => void activity(selected, row) : undefined} />
                      <Box className="integration-item-name" title={job.externalId}>
                        <Typography>{row.displayName}</Typography>
                        {row.displayName !== job.externalId && <Typography variant="caption" color="text.secondary">{job.externalId}</Typography>}
                      </Box>
                      <Typography variant="caption" color="text.secondary">{jobTypeLabel[job.type]}</Typography>
                      {available && <Tooltip title={job.detectedType ? 'Confirm the type change before synchronizing.' : ''}>
                        <span><Button size="small" disabled={working || !!job.detectedType}
                          aria-label={'Sync Parameters for ' + row.displayName}
                          onClick={() => void activity(selected, row, true)}>Sync Parameters</Button></span>
                      </Tooltip>}
                      {selected.active && <RowAction name={row.displayName} restore={!job.active}
                        reason={blocked[job.id] ?? (disabled ? 'A change is pending.' : last ? 'Archive the connection to archive its last active job.' : undefined)}
                        action={() => actOnJob(selected, row)} />}
                    </ListItem>
                    {job.detectedType && <Alert severity="error"
                      action={available && <Button disabled={disabled} onClick={() => actOnJob(selected, row, true)}>Review type change</Button>}>
                      {jobTypeLabel[job.type]} → {jobTypeLabel[job.detectedType]}. Confirmation required.
                    </Alert>}
                  </Box>;
                })}
              </List>
            </>)}
        </Stack>}
      </Stack>
    </Box>
    <Dialog open={!!dialog} onClose={() => setDialog(null)}>
      <DialogTitle>{dialog?.title}</DialogTitle>
      <DialogContent>
        <Typography>{dialog?.text}</Typography>
        {dialog?.items?.length ? <ul>{dialog.items.map(item => <li key={item}>{item}</li>)}</ul> : null}
      </DialogContent>
      <DialogActions>
        <Button autoFocus onClick={() => setDialog(null)}>Cancel</Button>
        <Button color="warning" variant={primaryButton} onClick={() => {
          setDialog(null);
          if (dialog) {
            void write(dialog.request);
          }
        }}>Confirm</Button>
      </DialogActions>
    </Dialog>
  </Stack>;
}
