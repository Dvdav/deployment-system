import { AppBar, Container, CssBaseline, Toolbar, Typography } from '@mui/material';
import SystemStatus from '../features/system/SystemStatus';

export default function App() {
  return (
    <>
      <CssBaseline />
      <AppBar position="static" elevation={0} sx={{ bgcolor: '#18364a' }}>
        <Toolbar><Typography component="h1" variant="h6">Deployment System</Typography></Toolbar>
      </AppBar>
      <Container component="main" maxWidth="sm" sx={{ py: 6 }}>
        {window.location.pathname === '/' ? <SystemStatus /> : <Typography>Page not found</Typography>}
      </Container>
    </>
  );
}
