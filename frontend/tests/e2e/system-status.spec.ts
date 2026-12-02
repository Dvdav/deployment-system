import { execFileSync } from 'node:child_process';
import { randomBytes, randomUUID } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { expect, test } from '@playwright/test';

test('refreshes real service status through database and backend outages', async ({ page }) => {
  const project = 'ds-e2e-' + randomUUID();
  const cwd = fileURLToPath(new URL('../../../', import.meta.url));
  const env = {
    ...process.env,
    POSTGRES_VOLUME: project + '-data',
    POSTGRES_USER: 'acceptance',
    POSTGRES_DB: 'acceptance',
    POSTGRES_PASSWORD: randomBytes(24).toString('hex'),
    FRONTEND_PORT: '0',
  };
  function compose(...args: string[]) {
    return execFileSync('docker', ['compose', '--env-file', '/dev/null', '-p', project, '-f', 'compose.yaml', ...args],
      { cwd, env, encoding: 'utf8', stdio: ['ignore', 'pipe', 'inherit'] }).trim();
  }
  async function refresh(status: number) {
    const response = page.waitForResponse(r => r.url().endsWith('/api/health/ready'));
    await page.getByRole('button', { name: 'Refresh status' }).click();
    expect((await response).status()).toBe(status);
  }

  try {
    compose('up', '--build', '-d', '--wait', '--wait-timeout', '120');
    await page.goto('http://' + compose('port', 'frontend', '8080'));
    const up = page.getByText(/\bUP$/);
    await expect(up).toHaveCount(2);
    await refresh(200);
    await expect(up).toHaveCount(2);

    compose('stop', 'postgres');
    await refresh(503);
    await expect(up).toHaveCount(1);
    await expect(page.getByText(/\bDOWN$/)).toBeVisible();

    compose('up', '-d', '--wait');
    await refresh(200);
    await expect(up).toHaveCount(2);

    compose('stop', 'backend');
    await page.getByRole('button', { name: 'Refresh status' }).click();
    await expect(page.getByText(/\bUNREACHABLE$/)).toBeVisible({ timeout: 10_000 });
    await expect(page.getByText(/\bUNKNOWN$/)).toBeVisible();
  } finally {
    compose('down', '--volumes', '--rmi', 'local');
  }
});
