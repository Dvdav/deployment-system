import { execFileSync } from 'node:child_process';
import { randomBytes, randomUUID } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { expect, test } from '@playwright/test';

test('manages environments and hosts through the real API and resolves a lost write response', async ({ page }) => {
  page.setDefaultTimeout(10000);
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
  try {
    compose('up', '--build', '-d', '--wait', '--wait-timeout', '120');
    const base = 'http://' + compose('port', 'frontend', '8080');
    await page.goto(base + '/environments');
    await expect(page.getByText('Select an environment')).toBeVisible();
    const add = async (label: string, field: string, value: string) => {
      await page.getByRole('button', { name: label, exact: true }).click();
      const input = page.getByRole('textbox', { name: field, exact: true });
      await input.fill(value);
      await input.press('Enter');
    };
    await add('Add Environment', 'Environment name', 'qa');
    await expect(page.getByText('No servers configured')).toBeVisible();
    await add('Add Server', 'Server name', 'HOST.EXAMPLE.');
    await expect(page.getByText('host.example', { exact: true })).toBeVisible();
    await add('Add Server', 'Server name', 'host.example');
    await expect(page.getByText('host.example', { exact: true })).toHaveCount(1);
    await page.getByLabel('Search servers').fill('absent');
    await expect(page.getByText('No matching servers')).toBeVisible();
    await page.getByRole('button', { name: 'Clear' }).click();
    await page.getByRole('button', { name: 'qa', exact: true }).dblclick();
    await page.getByLabel('Environment name').fill('release');
    await page.getByLabel('Environment name').press('Enter');
    const release = page.getByRole('button', { name: 'release', exact: true });
    await expect(release).toBeVisible();
    page.once('dialog', dialog => dialog.accept());
    await release.dragTo(page.getByRole('region', { name: 'Test', exact: true }));
    await expect(page.getByRole('region', { name: 'Test', exact: true }).getByText('release')).toBeVisible();
    await page.reload();
    await expect(page.getByText('host.example', { exact: true })).toBeVisible();

    await page.getByRole('button', {name:'Add Server'}).click();
    await page.getByLabel('Server name').fill('draft');
    await page.getByLabel('Server name').press('Escape');
    await expect(page.getByLabel('Server name')).toHaveCount(0);

    // Commit the request upstream, then drop its HTTP response before it reaches the browser.
    await page.route('**/api/environments', async route => {
      await route.fetch();
      await route.abort('failed');
    }, { times: 1 });
    await add('Add Environment', 'Environment name', 'recovered');
    await expect(page.getByRole('heading', { name: 'recovered' })).toBeVisible();
    // Make the displayed version stale through an independent API client.
    const all = await (await page.request.get(base + '/api/environments')).json();
    const recovered = all.find((row: {name: string}) => row.name === 'recovered');
    const changed = await page.request.patch(base + '/api/environments/' + recovered.id, {
      data: {name: 'external', expectedVersion: recovered.version}
    });
    expect(changed.ok()).toBeTruthy();
    await page.getByRole('button', {name:'recovered', exact:true}).dblclick();
    const editing = page.getByLabel('Environment name');
    await editing.fill('my draft');
    await editing.press('Enter');
    await expect(page.getByText('Environment has changed.')).toBeVisible();
    await expect(editing).toHaveValue('my draft');
    page.once('dialog', dialog => dialog.dismiss());
    await release.click();
    await expect(editing).toHaveValue('my draft');
    await editing.press('Escape');
    await expect(page.getByRole('button', {name:'external', exact:true})).toBeVisible();

    await page.route('**/hosts', route => route.fulfill({status:503, json:{detail:'Host list unavailable'}}), {times:1});
    await release.click();
    await expect(page.getByText(/Host list unavailable/)).toBeVisible();
    await page.getByRole('button', {name:'Retry'}).click();
    await expect(page.getByText('host.example', {exact:true})).toBeVisible();
    await page.screenshot({path:test.info().outputPath('environments.png'), fullPage:true});
    await release.click();
    page.once('dialog', dialog => dialog.accept());
    await page.getByRole('button', { name: 'Archive release' }).click({force:true});
    await expect(release).toHaveCount(0);
    await page.getByLabel('Show archived').check();
    await release.click();
    await expect(page.getByRole('button', {name:'Add Server'})).toBeDisabled();
    page.once('dialog', dialog => dialog.accept());
    await page.getByRole('button', { name: 'Restore release' }).click({force:true});
    await expect(page.getByRole('button', {name:'Add Server'})).toBeEnabled();
    await expect(page.getByText('host.example', {exact:true})).toBeVisible();
    page.once('dialog', dialog => dialog.accept());
    await page.getByRole('button', {name:'Remove host.example'}).click({force:true});
    await expect(page.getByText('No servers configured')).toBeVisible();
  } finally {
    compose('down', '--volumes', '--rmi', 'local');
  }
});
