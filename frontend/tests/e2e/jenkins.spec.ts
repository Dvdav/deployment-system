import { execFileSync } from 'node:child_process';
import { randomBytes, randomUUID } from 'node:crypto';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { expect, test } from '@playwright/test';

if (process.env.DS_JENKINS_E2E_TOKEN) {
  test.use({ trace: 'off', screenshot: 'off', video: 'off' });
}

test('manages Jenkins connections and Jobs using the real Deployment System stack', async ({ page }) => {
  const project = 'ds-jenkins-e2e-' + randomUUID();
  const cwd = fileURLToPath(new URL('../../../', import.meta.url));
  const folder = mkdtempSync(join(tmpdir(), 'ds-jenkins-e2e-'));
  const keys = join(folder, 'keys.yaml');
  writeFileSync(keys, 'active-key-id: browser-test\nkeys:\n  browser-test: ' + randomBytes(32).toString('base64') + '\n',
    { mode: 0o444 });
  const external = process.env.DS_JENKINS_E2E_URL;
  const env = {
    ...process.env,
    DS_ENCRYPTION_KEYS_FILE: keys,
    DS_SECURITY_JENKINS_ALLOWED_HOSTS: '127.0.0.1',
    POSTGRES_VOLUME: project + '-data',
    POSTGRES_USER: 'acceptance',
    POSTGRES_DB: 'acceptance',
    POSTGRES_PASSWORD: randomBytes(24).toString('hex'),
    FRONTEND_PORT: '0',
  };
  function compose(...args: string[]) {
    return execFileSync('docker', ['compose', '--env-file', '/dev/null', '-p', project, '-f', 'compose.yaml',
      '-f', 'compose.nexus.yaml', '-f', 'frontend/tests/e2e/compose.jenkins-test.yaml', ...args],
    { cwd, env, encoding: 'utf8', stdio: ['ignore', 'pipe', 'inherit'] }).trim();
  }
  try {
    let base = external;
    if (!base) {
      compose('up', '--build', '-d', '--wait', '--wait-timeout', '120');
      base = 'http://' + compose('port', 'frontend', '8080');
    }
    const token = process.env.DS_JENKINS_E2E_TOKEN ?? 'first-fixture-token';
    const replacement = process.env.DS_JENKINS_E2E_REPLACEMENT ?? 'second-fixture-token';
    const username = process.env.DS_JENKINS_E2E_USERNAME ?? 'ds-reader';
    const jenkins = process.env.DS_JENKINS_E2E_JENKINS ?? 'http://127.0.0.1:18087/jenkins';
    await page.goto(base + '/jenkins-connections');
    await expect(page.getByText('Select a Jenkins connection')).toBeVisible();
    await page.getByRole('button', { name: 'Add connection', exact: true }).click();
    const save = page.getByRole('button', { name: 'Save', exact: true });
    await save.click();
    await expect(page.getByText('Enter one to 25 unique job paths, one per line.')).toBeVisible();
    await page.getByLabel('Name', { exact: true }).fill('Browser Jenkins');
    await page.getByLabel('URL').fill(jenkins);
    await page.getByLabel('Jenkins username').fill(username);
    await page.getByLabel('API token').fill('incorrect-fixture-token');
    await page.getByLabel('Job paths').fill('Deploy\nServices');
    await save.click();
    await expect(page.getByRole('alert').getByText(/could not authenticate|lacks read access/i).first()).toBeVisible();
    await expect(page.getByLabel('Job paths')).toHaveValue('Deploy\nServices');
    await page.getByLabel('API token').fill(token);

    await page.route('**/api/jenkins-connections', async route => {
      expect(route.request().method()).toBe('POST');
      expect((await route.fetch()).ok()).toBeTruthy();
      await route.abort('failed');
    }, { times: 1 });
    await save.click();
    await expect(page.getByRole('heading', { name: 'Browser Jenkins' })).toBeVisible();
    await expect(page.getByLabel('API token')).toHaveCount(0);

    const connections = await (await page.request.get(base + '/api/jenkins-connections')).json();
    expect(connections).toHaveLength(1);
    const connection = connections[0];
    const jobsUrl = base + '/api/jenkins-connections/' + connection.id + '/jobs';
    const deploy = (await (await page.request.get(jobsUrl)).json())
      .find((entry: { job: { externalId: string } }) => entry.job.externalId === 'Deploy').job.id;
    await expect(page.getByRole('button', { name: 'Check Services · Verified' })).toBeVisible();
    await page.getByRole('button', { name: 'Sync Parameters for Deploy' }).click();
    await expect(page.getByText('Parameter contract unchanged.')).toBeVisible();
    await page.getByRole('button', { name: 'Sync Parameters for Services' }).click();
    await expect(page.getByText('This Multibranch Pipeline has no previously synchronized branches.')).toBeVisible();

    await page.getByRole('button', { name: 'Replace API token' }).click();
    await page.getByLabel('Jenkins username').fill(username);
    await page.getByLabel('API token').fill(replacement);
    await save.click();
    await page.getByRole('button', { name: 'Check Deploy · Not verified' }).click();
    await expect(page.getByRole('button', { name: 'Check Deploy · Verified' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Check Services · Not verified' })).toBeVisible();

    await page.getByLabel('Search job paths').fill('no-match');
    await expect(page.getByText('No matching jobs')).toBeVisible();
    await page.getByRole('button', { name: 'Clear job search' }).click();
    await page.getByRole('button', { name: 'Archive Deploy' }).click({ force: true });
    await page.getByRole('dialog').getByRole('button', { name: 'Confirm' }).click();
    await expect(page.getByRole('button', { name: 'Archive Services' })).toBeDisabled();
    await page.getByLabel('Show archived').check();
    await page.getByRole('button', { name: 'Restore Deploy' }).click({ force: true });
    await expect(page.getByRole('dialog').getByText('Restore archived job?')).toBeVisible();
    await page.getByRole('dialog').getByRole('button', { name: 'Confirm' }).click();
    await expect(page.getByRole('button', { name: 'Check Deploy · Verified' })).toBeVisible();
    const after = await (await page.request.get(jobsUrl)).json();
    expect(after[0].job.id).toBe(deploy);

    await page.getByRole('button', { name: 'Edit connection' }).click();
    await page.getByLabel('Name', { exact: true }).fill('My draft');
    const configUrl = base + '/api/jenkins-connections/' + connection.id;
    const saved = await (await page.request.get(configUrl)).json();
    expect((await page.request.patch(configUrl, { data: { expectedVersion: saved.version,
      name: 'Remote edit', description: 'Updated elsewhere' } })).ok()).toBeTruthy();
    await save.click();
    await expect(page.getByText('Current saved name: Remote edit')).toBeVisible();
    await expect(page.getByLabel('Name', { exact: true })).toHaveValue('My draft');
    await expect(page.getByLabel('Description')).toHaveValue('Updated elsewhere');
    await page.getByLabel('Name', { exact: true }).press('Escape');
    await expect(page.getByRole('heading', { name: 'Remote edit' })).toBeVisible();

    await page.getByRole('button', { name: 'Archive Remote edit' }).click({ force: true });
    await expect(page.getByRole('dialog').getByText('Services')).toBeVisible();
    await page.getByRole('dialog').getByRole('button', { name: 'Confirm' }).click();
    await expect(page.getByText('Select a Jenkins connection')).toBeVisible();
    await page.getByRole('button', { name: 'Remote edit', exact: true }).click();
    await expect(page.getByRole('button', { name: 'Add job' })).toBeDisabled();
    await expect(page.getByRole('button', { name: 'Check Deploy · Verified' })).toHaveCount(0);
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
