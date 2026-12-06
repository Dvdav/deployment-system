type Status = 'SUCCESS' | 'DEGRADED' | 'UNREACHABLE';

export type Diagnostics = {
  status: Status | null;
  message: string;
  checkedAt: string | null;
};

type Entity = {
  id: string;
  name: string;
  status: 'ACTIVE' | 'INACTIVE';
  diagnostics: Diagnostics;
};

export type Connection = Entity & {
  url: string;
  description: string | null;
  version: string;
};

export type RepositoryType = 'SNAPSHOT' | 'RELEASE';
export type Repository = Entity & { type: RepositoryType };
export type Dependency = { id: string; type: string; name: string };
export type Receipt = { status: 'UNKNOWN' | 'PENDING' | 'REJECTED' | 'COMMITTED'; resourceId: string | null };

export class NexusProblem extends Error {
  constructor(
    readonly code: string,
    message: string,
    readonly field?: string,
    readonly correlationId?: string,
    readonly dependencies: Dependency[] = [],
  ) {
    super(message);
  }
}

export async function nexusApi<T>(path = '', method = 'GET', body?: unknown, operation?: string): Promise<T> {
  const response = await fetch('/api/nexus-connections' + path, {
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
      throw new NexusProblem(value.code, value.detail, value.field, value.correlationId, value.dependencies);
    }
    throw new Error('The deployment system did not return a result.');
  }
  return value;
}

export function visibleProblem(error: unknown, fallback: string) {
  if (error instanceof NexusProblem) {
    return error;
  }
  return new NexusProblem('REQUEST_FAILED', fallback);
}
