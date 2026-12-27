import { AppShell } from './app/layout/AppShell';
import { FoundationStatusPage } from './modules/monitoring/pages/FoundationStatusPage';

export default function App() {
  return (
    <AppShell>
      <FoundationStatusPage />
    </AppShell>
  );
}
