import { integrationRequest } from '../../shared/api/integration';
import type { Diagnostics } from '../../shared/ui/CheckIndicator';
export { IntegrationProblem as NexusProblem, visibleProblem } from '../../shared/api/integration';
export type { Receipt } from '../../shared/api/integration';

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
export function nexusApi<T>(path = '', method = 'GET', body?: unknown, operation?: string): Promise<T> {
  return integrationRequest<T>('/api/nexus-connections', path, method, body, operation);
}
