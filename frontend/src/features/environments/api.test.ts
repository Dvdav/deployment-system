import { describe, expect, it } from 'vitest';
import { Environment, orderPayload } from './api';

describe('environment ordering', () => {
  const a: Environment = { id: 'a', name: 'A', environmentGroup: 'DEVELOPMENT', status: 'ACTIVE', version: '4', sortOrder: 0 };
  const b: Environment = { ...a, id: 'b', version: '7', sortOrder: 1 };
  it('moves to an empty group with complete versioned lists', () => {
    expect(orderPayload([a, b], b, 'TESTING').groups).toEqual([
      { environmentGroup: 'DEVELOPMENT', environments: [{ id: 'a', expectedVersion: '4' }] },
      { environmentGroup: 'TESTING', environments: [{ id: 'b', expectedVersion: '7' }] },
    ]);
  });
  it('reorders in place and omits archived rows', () => {
    expect(orderPayload([a, b, { ...a, id: 'x', status: 'ARCHIVED' }], b, 'DEVELOPMENT', 'a').groups[0]
      .environments.map(row => row.id)).toEqual(['b', 'a']);
  });
});
