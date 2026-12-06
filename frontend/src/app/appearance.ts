import { alpha, createTheme, getContrastRatio } from '@mui/material/styles';

const storageKey = 'deployment-system.appearance';
export const colorFields = {
  accent: 'Accent and primary buttons',
  background: 'Page background',
  surface: 'Panels',
  text: 'Text',
  navigation: 'Navigation bar',
} as const;

export type Appearance = Record<keyof typeof colorFields, string> & {
  radius: number;
  density: 'comfortable' | 'compact';
  primaryButton: 'contained' | 'outlined';
};

export const presets: Record<'Indigo' | 'Graphite' | 'Crimson' | 'Forest', Appearance> = {
  Indigo: {
    accent: '#4f46e5', background: '#f3f5fa', surface: '#ffffff', text: '#182238', navigation: '#151b2d',
    radius: 12, density: 'comfortable', primaryButton: 'contained',
  },
  Graphite: {
    accent: '#bdd0ff', background: '#151922', surface: '#202631', text: '#f2f5fc', navigation: '#10141b',
    radius: 8, density: 'compact', primaryButton: 'contained',
  },
  Crimson: {
    accent: '#ef5964', background: '#161719', surface: '#222326', text: '#f5f4f4', navigation: '#101113',
    radius: 8, density: 'compact', primaryButton: 'contained',
  },
  Forest: {
    accent: '#17634d', background: '#f1f5f2', surface: '#ffffff', text: '#182b24', navigation: '#18332a',
    radius: 10, density: 'comfortable', primaryButton: 'outlined',
  },
};

export function readAppearance(): Appearance {
  try {
    const saved: Partial<Appearance> = JSON.parse(localStorage.getItem(storageKey) ?? '{}') ?? {};
    const appearance = { ...presets.Indigo };
    for (const field of Object.keys(colorFields) as (keyof typeof colorFields)[]) {
      const color = saved[field];
      if (typeof color === 'string' && /^#[\da-f]{6}$/i.test(color)) {
        appearance[field] = color;
      }
    }
    if (typeof saved.radius === 'number' && Number.isInteger(saved.radius) && saved.radius >= 0 && saved.radius <= 24) {
      appearance.radius = saved.radius;
    }
    if (saved.density === 'compact') {
      appearance.density = saved.density;
    }
    if (saved.primaryButton === 'outlined') {
      appearance.primaryButton = saved.primaryButton;
    }
    return appearance;
  } catch {
    return { ...presets.Indigo };
  }
}

export function saveAppearance(appearance: Appearance): boolean {
  try {
    localStorage.setItem(storageKey, JSON.stringify(appearance));
    return true;
  } catch {
    return false;
  }
}

export function foregroundFor(color: string) {
  return getContrastRatio(color, '#ffffff') >= getContrastRatio(color, '#000000') ? '#ffffff' : '#000000';
}

function accessibleAccent(appearance: Appearance) {
  return getContrastRatio(appearance.accent, appearance.surface) >= 4.5
    ? appearance.accent
    : foregroundFor(appearance.surface);
}

export function makeTheme(appearance: Appearance) {
  const compact = appearance.density === 'compact';
  const dark = foregroundFor(appearance.surface) === '#ffffff';
  return createTheme({
    palette: {
      mode: dark ? 'dark' : 'light',
      background: { default: appearance.background, paper: appearance.surface },
      text: { primary: appearance.text, secondary: alpha(appearance.text, 0.72) },
      primary: { main: appearance.accent, contrastText: foregroundFor(appearance.accent) },
      divider: alpha(appearance.text, 0.15),
    },
    shape: { borderRadius: appearance.radius },
    typography: {
      fontFamily: 'Inter, system-ui, -apple-system, BlinkMacSystemFont, sans-serif',
      button: { textTransform: 'none', fontWeight: 650 },
    },
    components: {
      MuiButton: {
        defaultProps: { disableElevation: true },
        styleOverrides: {
          root: { minHeight: compact ? 36 : 42, borderRadius: appearance.radius, paddingInline: compact ? 12 : 16 },
          outlinedPrimary: { color: accessibleAccent(appearance), borderColor: alpha(accessibleAccent(appearance), 0.48) },
          textPrimary: { color: accessibleAccent(appearance) },
        },
      },
      MuiCssBaseline: {
        styleOverrides: {
          ':root': {
            '--app-accent': appearance.accent,
            '--app-accent-text': accessibleAccent(appearance),
            '--app-surface': appearance.surface,
            '--app-text': appearance.text,
            '--app-secondary-text': alpha(appearance.text, 0.72),
            '--app-border': alpha(appearance.text, 0.15),
            '--app-hover': alpha(appearance.text, 0.055),
            '--app-selected': alpha(appearance.accent, dark ? 0.17 : 0.09),
            '--app-radius': appearance.radius + 'px',
            '--app-row-height': compact ? '36px' : '44px',
            '--app-panel-space': compact ? '16px' : '24px',
          },
          ':focus-visible': { outline: '2px solid currentColor', outlineOffset: 3 },
        },
      },
    },
  });
}
