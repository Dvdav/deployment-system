export const groups = ['DEVELOPMENT', 'TESTING', 'PRODUCTION'] as const;
export type Group = typeof groups[number];
export const groupName = { DEVELOPMENT: 'Development', TESTING: 'Test', PRODUCTION: 'Production' };
export type Environment = { id: string; name: string; environmentGroup: Group; status: 'ACTIVE' | 'ARCHIVED'; sortOrder: number; version: string };
export type Host = { id: string; name: string };
export type Hosts = { hosts: Host[]; version: string };
export class Problem extends Error {
  constructor(message: string, readonly code: string, readonly archivedEnvironment?: Environment) { super(message); }
}

export async function api<T>(path: string, method = 'GET', body?: unknown, operation?: string): Promise<T> {
  const response = await fetch('/api/environments' + path, {
    method, cache: 'no-store', signal: AbortSignal.timeout(15000),
    headers: { 'Content-Type': 'application/json', ...(operation ? { 'X-Operation-Id': operation } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const result = await response.json();
  if (!response.ok) {
    if (response.status < 500 && result.code) {
      throw new Problem(result.detail, result.code, result.archivedEnvironment);
    }
    throw new Error(result.detail || 'The server is unavailable.');
  }
  return result;
}

export function orderPayload(rows: Environment[], moved: Environment, target: Group, before?: string) {
  return { groups: groups.filter(group => group === moved.environmentGroup || group === target).map(group => {
    const list = rows.filter(row => row.status === 'ACTIVE' && row.environmentGroup === group && row.id !== moved.id);
    if (group === target) {
      const index = list.findIndex(row => row.id === before);
      list.splice(index < 0 ? list.length : index, 0, moved);
    }
    return { environmentGroup: group, environments: list.map(row => ({ id: row.id, expectedVersion: row.version })) };
  }) };
}
