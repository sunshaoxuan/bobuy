import { Grid } from 'antd';
import ProcurementDashboard from '../components/ProcurementDashboard';
import MobileTrip from './MobileTrip';

export default function ProcurementHUD() {
  const screens = Grid.useBreakpoint();
  if (screens.md === undefined) return null;
  return screens.md ? <ProcurementDashboard /> : <MobileTrip />;
}
