export type Dependency = { id: string; type: string; name: string };
export type Receipt = { status: 'UNKNOWN' | 'PENDING' | 'REJECTED' | 'COMMITTED'; resourceId: string | null };

export class IntegrationProblem extends Error {
  constructor(
    readonly code: string,
    message: string,
    readonly field?: string,
    readonly correlationId?: string,
    readonly dependencies: Dependency[] = [],
    readonly confirmation?: unknown,
  ) {
    super(message);
  }
}

export async function integrationRequest<T>(base: string, path: string, method: string, body?: unknown, operation?: string): Promise<T> {
  const response = await fetch(base + path, {
    method,
    cache: 'no-store',
    signal: AbortSignal.timeout(method === 'GET' ? 10000 : 40000),
    headers: {
      ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
      ...(operation ? { 'X-Operation-Id': operation } : {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (response.status === 204) {
    return undefined as T;
  }
  const value = await response.json();
  if (!response.ok) {
    if (typeof value?.code === 'string') {
      throw new IntegrationProblem(value.code, value.detail, value.field, value.correlationId, value.dependencies, value.confirmation);
    }
    throw new Error('The deployment system did not return a result.');
  }
  return value;
}

export function visibleProblem(error: unknown, fallback: string) {
  return error instanceof IntegrationProblem ? error : new IntegrationProblem('REQUEST_FAILED', fallback);
}
