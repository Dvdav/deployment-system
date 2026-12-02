export type Status = 'UP' | 'DOWN' | 'UNKNOWN' | 'UNREACHABLE';

export interface Readiness {
  backend: Status;
  database: Status;
  message?: string;
}

export async function readReadiness(signal: AbortSignal): Promise<Readiness> {
  const timeout = AbortSignal.timeout(5000);
  const requestSignal = AbortSignal.any([signal, timeout]);
  const unreachable: Readiness = {
    backend: 'UNREACHABLE', database: 'UNKNOWN', message: 'Backend unreachable. Try refreshing.',
  };
  const invalid: Readiness = {
    backend: 'UNKNOWN', database: 'UNKNOWN', message: 'Unexpected response from the status API.',
  };
  try {
    const response = await fetch('/api/health/ready', { signal: requestSignal, cache: 'no-store' });
    if (response.status === 502 && response.headers.get('X-Backend-Unreachable') === '1') {
      return unreachable;
    }
    const body = await response.json();
    if (response.status === 200 && body?.status === 'UP' && body.database === 'UP') {
      return { backend: 'UP', database: 'UP' };
    }
    if (response.status === 503 && body?.status === 'DOWN' && body.database === 'DOWN') {
      return { backend: 'UP', database: 'DOWN', message: 'PostgreSQL is unavailable.' };
    }
    return invalid;
  } catch (error) {
    if (timeout.aborted) {
      return { ...unreachable, message: 'Backend status request timed out.' };
    }
    return error instanceof SyntaxError ? invalid : unreachable;
  }
}
