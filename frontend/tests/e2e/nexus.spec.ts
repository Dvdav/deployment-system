import { execFileSync } from 'node:child_process';
import { randomBytes, randomUUID } from 'node:crypto';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { expect, test } from '@playwright/test';

test('manages Nexus connections and repositories through the real application', async ({ page }) => {
  const project = 'ds-nexus-e2e-' + randomUUID();
  const cwd = fileURLToPath(new URL('../../../', import.meta.url));
  const folder = mkdtempSync(join(tmpdir(), 'ds-nexus-e2e-'));
  const keys = join(folder, 'keys.yaml');
  // The host directory is private. The mounted test-only file must be readable by the container's service user.
  writeFileSync(keys, 'active-key-id: browser-test\nkeys:\n  browser-test: ' + randomBytes(32).toString('base64') + '\n',
    { mode: 0o444 });
  const external = process.env.DS_NEXUS_E2E_URL;
  const env = {
    ...process.env,
    DS_ENCRYPTION_KEYS_FILE: keys,
    DS_SECURITY_NEXUS_ALLOWED_HOSTS: '127.0.0.1',
    POSTGRES_VOLUME: project + '-data',
    POSTGRES_USER: 'acceptance',
    POSTGRES_DB: 'acceptance',
    POSTGRES_PASSWORD: randomBytes(24).toString('hex'),
    FRONTEND_PORT: '0',
  };
  function compose(...args: string[]) {
    return execFileSync('docker', ['compose', '--env-file', '/dev/null', '-p', project, '-f', 'compose.yaml',
      '-f', 'compose.nexus.yaml', '-f', 'frontend/tests/e2e/compose.nexus-test.yaml', ...args],
    { cwd, env, encoding: 'utf8', stdio: ['ignore', 'pipe', 'inherit'] }).trim();
  }
  try {
    let base = external;
    if (!base) {
      compose('up', '--build', '-d', '--wait', '--wait-timeout', '120');
      base = 'http://' + compose('port', 'frontend', '8080');
    }
    await page.goto(base + '/nexus-connections');
    await expect(page.getByText('Select a Nexus connection')).toBeVisible();
    await page.getByRole('button', { name: 'Add connection', exact: true }).click();
    await page.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(page.getByText('Enter a name.')).toBeVisible();

    await page.getByLabel('Name', { exact: true }).fill('Browser Nexus');
    await page.getByLabel('URL', { exact: true }).fill(process.env.DS_NEXUS_E2E_FIXTURE_URL || 'http://127.0.0.1:18083/nexus/');
    await page.getByLabel('Token Username').fill('test-user');
    await page.getByLabel('Token Passcode').fill('test-passcode');

    // Allow the write to reach the application and drop only the browser's copy of its response.
    await page.route('**/api/nexus-connections', async route => {
      expect(route.request().method()).toBe('POST');
      expect((await route.fetch()).ok()).toBeTruthy();
      await route.abort('failed');
    }, { times: 1 });
    await page.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Browser Nexus' })).toBeVisible();
    await expect(page.getByLabel('Token Passcode')).toHaveCount(0);

    const connections = await (await page.request.get(base + '/api/nexus-connections')).json();
    expect(connections).toHaveLength(1);
    const id = connections[0].id;
    const addRepository = async (name: string) => {
      await page.getByRole('button', { name: 'Add repository', exact: true }).click();
      await page.getByLabel('Repository name').fill(name);
      await page.getByRole('button', { name: 'Save', exact: true }).click();
    };
    await addRepository('build-releases');
    await expect(page.getByRole('button', { name: 'Check build-releases · Verified' })).toBeVisible();
    await page.getByLabel('Search repositories').fill('unknown');
    await expect(page.getByText('No matching repositories')).toBeVisible();
    await page.getByRole('button', { name: 'Clear repository search' }).click();

    await page.getByRole('button', { name: 'Replace Token' }).click();
    await page.getByLabel('Token Username').fill('test-user');
    await page.getByLabel('Token Passcode').fill('rotated-passcode');
    await page.getByRole('button', { name: 'Save', exact: true }).click();
    const unchecked = page.getByRole('button', { name: 'Check build-releases · Not verified' });
    await expect(unchecked).toBeVisible();
    await unchecked.click();
    await expect(page.getByRole('button', { name: 'Check build-releases · Verified' })).toBeVisible();

    const before = await (await page.request.get(base + '/api/nexus-connections/' + id + '/repositories')).json();
    await page.getByRole('button', { name: 'Archive build-releases' }).click({ force: true });
    await page.getByRole('dialog').getByRole('button', { name: 'Confirm' }).click();
    await expect(page.getByText('No repositories configured')).toBeVisible();
    await page.getByLabel('Show archived').check();
    await page.getByRole('button', { name: 'Restore build-releases' }).click({ force: true });
    await page.getByRole('dialog').getByRole('button', { name: 'Confirm' }).click();
    await expect(page.getByRole('button', { name: 'Check build-releases · Verified' })).toBeVisible();
    const after = await (await page.request.get(base + '/api/nexus-connections/' + id + '/repositories')).json();
    expect(after[0].id).toBe(before[0].id);

    await page.getByRole('button', { name: 'Edit connection' }).click();
    await page.getByLabel('Name', { exact: true }).fill('My draft');
    const beforeEdit = await (await page.request.get(base + '/api/nexus-connections/' + id)).json();
    expect((await page.request.patch(base + '/api/nexus-connections/' + id, {
      data: { expectedVersion: beforeEdit.version, name: 'Remote edit', description: 'Updated elsewhere' },
    })).ok()).toBeTruthy();
    await page.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(page.getByText('Current saved name: Remote edit')).toBeVisible();
    await expect(page.getByLabel('Name', { exact: true })).toHaveValue('My draft');
    await expect(page.getByLabel('Description')).toHaveValue('Updated elsewhere');
    await page.getByLabel('Name', { exact: true }).press('Escape');
    await expect(page.getByRole('heading', { name: 'Remote edit' })).toBeVisible();

    await page.screenshot({ path: test.info().outputPath('nexus-connections.png'), fullPage: true });
    await page.getByRole('button', { name: 'Archive Remote edit' }).click({ force: true });
    await expect(page.getByRole('dialog').getByText('build-releases')).toBeVisible();
    await page.getByRole('dialog').getByRole('button', { name: 'Confirm' }).click();
    await expect(page.getByText('Select a Nexus connection')).toBeVisible();
    await page.getByRole('button', { name: 'Remote edit', exact: true }).click();
    await expect(page.getByRole('button', { name: 'Add repository' })).toBeDisabled();
    await expect(page.getByRole('button', { name: 'Check build-releases · Verified' })).toHaveCount(0);
  } finally {
    try {
      if (!external) {
        compose('down', '--volumes', '--rmi', 'local');
      }
    } finally {
      rmSync(folder, { recursive: true, force: true });
    }
  }
});
