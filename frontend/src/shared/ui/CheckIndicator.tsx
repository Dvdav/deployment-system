import { Box, CircularProgress, IconButton, Tooltip } from '@mui/material';
export type Diagnostics = {
  status: 'SUCCESS' | 'DEGRADED' | 'UNREACHABLE' | null;
  message?: string;
  checkedAt: string | null;
};

const states = {
  SUCCESS: ['success.main', 'Verified'],
  DEGRADED: ['warning.main', 'Check degraded'],
  UNREACHABLE: ['error.main', 'Unreachable'],
  NOT_VERIFIED: ['text.secondary', 'Not verified'],
};

export default function CheckIndicator({ diagnostics, name, pending, check }: {
  diagnostics: Diagnostics; name: string; pending: boolean; check?: () => void;
}) {
  const [color, label] = states[diagnostics.status ?? 'NOT_VERIFIED'];
  const details = [label, diagnostics.message,
    diagnostics.checkedAt && new Date(diagnostics.checkedAt).toLocaleString()].filter(Boolean).join(' · ');
  const dot = <Box component="span" sx={{ display: 'block', width: 10, height: 10, borderRadius: '50%', bgcolor: color }} />;
  if (!check) {
    return <Tooltip title={details}>
      <Box component="span" aria-label={name + ' · ' + details} tabIndex={0} role="img" sx={{ p: 1 }}>{dot}</Box>
    </Tooltip>;
  }
  return <Tooltip title={pending ? 'Checking ' + name : details}>
    <span>
      <IconButton size="small" aria-label={'Check ' + name + ' · ' + label} onClick={check} disabled={pending}>
        {pending ? <CircularProgress size={13} aria-label={'Checking ' + name} /> : dot}
      </IconButton>
    </span>
  </Tooltip>;
}
