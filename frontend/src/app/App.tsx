import { lazy, Suspense, useMemo, useState } from 'react';
import { AppBar, Box, Button, Container, CssBaseline, Skeleton, Toolbar, Typography } from '@mui/material';
import { alpha, ThemeProvider } from '@mui/material/styles';
import Environments from '../features/environments/Environments';
import SystemStatus from '../features/system/SystemStatus';
import AppearanceSettings from './AppearanceSettings';
import { type Appearance, foregroundFor, makeTheme, readAppearance, saveAppearance } from './appearance';

const JenkinsConnections = lazy(() => import('../features/jenkins/JenkinsConnections'));
const NexusConnections = lazy(() => import('../features/nexus/NexusConnections'));

export default function App() {
  const [appearance, setAppearance] = useState(readAppearance);
  const [settingsOpen, openSettings] = useState(false);
  const [saved, setSaved] = useState(true);
  const theme = useMemo(() => makeTheme(appearance), [appearance]);
  const path = window.location.pathname;
  const navigationText = foregroundFor(appearance.navigation);

  function changeAppearance(value: Appearance) {
    setAppearance(value);
    setSaved(saveAppearance(value));
  }

  return (
    <ThemeProvider theme={theme}>
      <CssBaseline />
      <AppBar position="static" elevation={0} sx={{ bgcolor: appearance.navigation, color: navigationText, backgroundImage: 'none' }}>
        <Container maxWidth="lg">
          <Toolbar disableGutters sx={{ gap: { xs: 1, sm: 2 }, flexWrap: 'wrap', py: 1.5 }}>
            <Typography variant="h6" component="p" fontWeight={750} sx={{ mr: 'auto', letterSpacing: '-0.025em' }}>
              Deployment System
            </Typography>
            <Box component="nav" aria-label="Main navigation" sx={{ display: 'flex', flexWrap: 'wrap', gap: 0.75 }}>
              {[['/', 'System status'], ['/environments', 'Environments'], ['/nexus-connections', 'Nexus connections'], ['/jenkins-connections', 'Jenkins connections']].map(([href, label]) => (
                <Button key={href} href={href} aria-current={path === href ? 'page' : undefined}
                  sx={{ color: 'inherit', bgcolor: path === href ? alpha(navigationText, 0.14) : 'transparent',
                    '&:hover': { bgcolor: alpha(navigationText, 0.2) } }}>
                  {label}
                </Button>
              ))}
            </Box>
            <Button variant="outlined" onClick={() => openSettings(true)} aria-haspopup="dialog"
              sx={{ color: 'inherit', borderColor: alpha(navigationText, 0.48),
                '&:hover': { borderColor: navigationText, bgcolor: alpha(navigationText, 0.1) } }}>
              Appearance
            </Button>
          </Toolbar>
        </Container>
      </AppBar>
      <Container component="main" maxWidth={path === '/' ? 'sm' : 'lg'} sx={{ py: { xs: 3, sm: 5 } }}>
        {path === '/' ? <SystemStatus primaryButton={appearance.primaryButton} />
          : path === '/environments' ? <Environments primaryButton={appearance.primaryButton} />
          : path === '/nexus-connections' ? <Suspense fallback={<Skeleton variant="rounded" height={130} aria-label="Loading Nexus connections" />}>
            <NexusConnections primaryButton={appearance.primaryButton} />
          </Suspense>
          : path === '/jenkins-connections' ? <Suspense fallback={<Skeleton variant="rounded" height={130} aria-label="Loading Jenkins connections" />}>
            <JenkinsConnections primaryButton={appearance.primaryButton} />
          </Suspense>
          : <Typography>Page not found</Typography>}
      </Container>
      <AppearanceSettings value={appearance} saved={saved} open={settingsOpen}
        onChange={changeAppearance} onClose={() => openSettings(false)} />
    </ThemeProvider>
  );
}
