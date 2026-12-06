import { AppBar, Container, CssBaseline, Toolbar, Typography } from '@mui/material';
import Environments from '../features/environments/Environments';
import SystemStatus from '../features/system/SystemStatus';

export default function App() {
  return (
    <>
      <CssBaseline />
      <AppBar position="static" elevation={0} sx={{ bgcolor: '#18364a' }}>
        <Toolbar><Typography component="h1" variant="h6">Deployment System</Typography><nav style={{ marginLeft: 'auto', display: 'flex', gap: 20 }}>
          <a style={{ color: 'white' }} href="/">System status</a>
          <a style={{ color: 'white' }} href="/environments">Environments</a>
        </nav></Toolbar>
      </AppBar>
      <Container component="main" maxWidth={window.location.pathname === '/environments' ? 'lg' : 'sm'} sx={{ py: 6 }}>
        {window.location.pathname === '/' ? <SystemStatus /> : window.location.pathname === '/environments' ? <Environments /> : <Typography>Page not found</Typography>}
      </Container>
    </>
  );
}
