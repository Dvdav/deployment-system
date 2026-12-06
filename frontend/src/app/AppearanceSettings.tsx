import { Alert, Box, Button, Drawer, MenuItem, Stack, TextField, Typography } from '@mui/material';
import { getContrastRatio } from '@mui/material/styles';
import { type Appearance, colorFields, presets } from './appearance';

type Props = {
  value: Appearance;
  open: boolean;
  saved: boolean;
  onChange: (value: Appearance) => void;
  onClose: () => void;
};

export default function AppearanceSettings({ value, open, saved, onChange, onClose }: Props) {
  const colorKeys = Object.keys(colorFields) as (keyof typeof colorFields)[];
  const lowContrast = getContrastRatio(value.text, value.surface) < 4.5
    || getContrastRatio(value.text, value.background) < 4.5;

  return (
    <Drawer anchor="right" open={open} onClose={onClose}
      slotProps={{ paper: { role: 'dialog', 'aria-labelledby': 'appearance-heading' } }}>
      <Stack spacing={2.5} sx={{ p: 3, width: 'min(420px, 100vw)', overflowY: 'auto' }}>
        <Stack direction="row" alignItems="center" justifyContent="space-between">
          <Typography id="appearance-heading" component="h2" variant="h6" fontWeight={750}>Appearance</Typography>
          <Button autoFocus onClick={onClose}>Close</Button>
        </Stack>
        <Typography color="text.secondary" variant="body2">Changes apply immediately and are saved in this browser.</Typography>
        <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap aria-label="Presets">
          {Object.entries(presets).map(([name, preset]) => (
            <Button key={name} variant="outlined" onClick={() => onChange({ ...preset })}>{name}</Button>
          ))}
        </Stack>
        {lowContrast && <Alert severity="warning">Text contrast is low against the page or panels.</Alert>}
        {!saved && <Alert severity="warning">This browser could not save your settings.</Alert>}
        <Stack spacing={1.5}>
          {colorKeys.map(field => (
            <Box key={field} component="label" sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 2 }}>
              <Typography component="span" variant="body2" fontWeight={600}>{colorFields[field]}</Typography>
              <input type="color" value={value[field]} onChange={event => onChange({ ...value, [field]: event.target.value })}
                style={{ width: 52, height: 34, padding: 2, border: '1px solid var(--app-border)', background: 'var(--app-surface)', borderRadius: 5, cursor: 'pointer' }}/>
            </Box>
          ))}
        </Stack>
        <TextField select size="small" label="Button style" value={value.primaryButton}
          onChange={event => onChange({ ...value, primaryButton: event.target.value as Appearance['primaryButton'] })}>
          <MenuItem value="contained">Solid</MenuItem>
          <MenuItem value="outlined">Outline</MenuItem>
        </TextField>
        <TextField select size="small" label="Density" value={value.density}
          onChange={event => onChange({ ...value, density: event.target.value as Appearance['density'] })}>
          <MenuItem value="comfortable">Comfortable</MenuItem>
          <MenuItem value="compact">Compact</MenuItem>
        </TextField>
        <Box component="label" sx={{ display: 'grid', gap: 1 }}>
          <Typography component="span" variant="body2" fontWeight={600}>Corner radius ({value.radius}px)</Typography>
          <input type="range" min={0} max={24} value={value.radius}
            onChange={event => onChange({ ...value, radius: Number(event.target.value) })}
            style={{ accentColor: 'var(--app-accent)' }}/>
        </Box>
        <Button onClick={() => onChange({ ...presets.Indigo })} sx={{ alignSelf: 'flex-start' }}>Reset to default</Button>
      </Stack>
    </Drawer>
  );
}
