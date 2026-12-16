import { Alert, Box, Button, IconButton, Tooltip, Typography } from '@mui/material';
import type { IntegrationProblem } from '../api/integration';

export function ProblemAlert({ problem, retry }: { problem: IntegrationProblem; retry?: () => void }) {
  return <Alert severity="error" action={retry && <Button onClick={retry}>Retry</Button>}>
    {problem.message}
    {problem.dependencies.length > 0 && <ul>
      {problem.dependencies.map(reference => <li key={reference.type + reference.id}>{reference.name} ({reference.type})</li>)}
    </ul>}
    {problem.correlationId && <Typography display="block" variant="caption">Reference {problem.correlationId}</Typography>}
  </Alert>;
}

export function RowAction({ name, restore, reason, action }: { name: string; restore?: boolean; reason?: string; action: () => void }) {
  return <Tooltip title={reason ?? (restore ? 'Restore' : 'Archive')}>
    <span className="integration-row-action" tabIndex={reason ? 0 : undefined}>
      <IconButton size="small" disabled={!!reason} aria-label={(restore ? 'Restore ' : 'Archive ') + name} onClick={action}>
        {restore ? '↶' : <Box component="span" className="integration-trash" aria-hidden="true" />}
      </IconButton>
    </span>
  </Tooltip>;
}
