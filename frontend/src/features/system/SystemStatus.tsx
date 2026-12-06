import { useEffect, useRef, useState } from 'react';
import { Box, Button, CircularProgress, Divider, Paper, Stack, Typography } from '@mui/material';
import { readReadiness, type Readiness, type Status } from '../../shared/api/readiness';

const indicators = {
  UP: ['✓', 'success.dark'], DOWN: ['✕', 'error.dark'],
  UNREACHABLE: ['✕', 'error.dark'], UNKNOWN: ['?', 'text.secondary'],
} as const;

function StatusRow({ label, status }: { label: string; status?: Status }) {
  return (
    <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ py: 2 }}>
      <Typography fontWeight={600}>{label}</Typography>
      {status && <Typography color={indicators[status][1]} fontWeight={700}>
        <span aria-hidden="true">{indicators[status][0]} </span>{status}
      </Typography>}
    </Stack>
  );
}

export default function SystemStatus({ primaryButton = 'contained' }: { primaryButton?: 'contained' | 'outlined' }) {
  const current = useRef<AbortController | null>(null);
  const [result, setResult] = useState<Readiness>();
  const [pending, setPending] = useState(true);

  async function refresh() {
    if (current.current) return;
    const controller = new AbortController();
    current.current = controller;
    setPending(true);
    const next = await readReadiness(controller.signal);
    if (controller.signal.aborted) return;
    current.current = null;
    setResult(next);
    setPending(false);
  }

  useEffect(() => {
    void refresh();
    return () => {
      current.current?.abort();
      current.current = null;
    };
  }, []);

  return (
    <Paper variant="outlined" sx={{ p: 4, borderRadius: 3 }}>
      <Box aria-live="polite">
        {pending && result && <Typography color="text.secondary">Previous check</Typography>}
        <Box sx={{ opacity: pending && result ? 0.6 : 1 }}>
          <StatusRow label="Backend API" status={result?.backend} />
          <Divider />
          <StatusRow label="PostgreSQL" status={result?.database} />
        </Box>
        {!pending && result?.message && <Typography sx={{ my: 1 }}>{result.message}</Typography>}
      </Box>
      <Button variant={primaryButton} disabled={pending} onClick={refresh} sx={{ mt: 2, textTransform: 'none' }}
        startIcon={pending && <CircularProgress size={16} color="inherit" />}>
        {pending ? 'Checking...' : 'Refresh status'}
      </Button>
    </Paper>
  );
}
