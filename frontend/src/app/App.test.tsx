import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import App from './App';
import { presets, readAppearance } from './appearance';

afterEach(() => {
  cleanup();
  localStorage.clear();
  window.history.replaceState(null, '', '/');
  vi.unstubAllGlobals();
});

it('applies custom appearance settings across mounts and resets to defaults', async () => {
  window.history.replaceState(null, '', '/environments');
  vi.stubGlobal('fetch', vi.fn(async () => new Response('[]')));
  const firstRender = render(<App />);
  await screen.findByRole('button', { name: 'Add Environment' });
  fireEvent.click(screen.getByRole('button', { name: 'Appearance' }));
  fireEvent.click(screen.getByRole('button', { name: 'Crimson' }));
  expect(readAppearance()).toEqual(presets.Crimson);
  fireEvent.click(screen.getByRole('button', { name: 'Graphite' }));
  const accent = screen.getByLabelText<HTMLInputElement>('Accent and primary buttons');
  expect(accent.value).toBe(presets.Graphite.accent);
  fireEvent.change(accent, { target: { value: '#ae2650' } });
  expect(readAppearance()).toEqual({ ...presets.Graphite, accent: '#ae2650' });

  firstRender.unmount();
  render(<App />);
  await screen.findByRole('button', { name: 'Add Environment' });
  fireEvent.click(screen.getByRole('button', { name: 'Appearance' }));
  expect(screen.getByLabelText<HTMLInputElement>('Accent and primary buttons').value).toBe('#ae2650');
  fireEvent.click(screen.getByRole('button', { name: 'Reset to default' }));
  expect(readAppearance()).toEqual(presets.Indigo);
});
