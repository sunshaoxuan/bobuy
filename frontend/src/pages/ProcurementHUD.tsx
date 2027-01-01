import { Navigate, useSearchParams } from 'react-router-dom';
import { VisibleTrip } from './TripDetail';
import { Grid } from 'antd';
import ProcurementDashboard from '../components/ProcurementDashboard';
import MobileTrip from './MobileTrip';

export default function ProcurementHUD() {
  const [params] = useSearchParams();
  const screens = Grid.useBreakpoint();
  if (screens.md === undefined) return null;
  if (!screens.md) return <MobileTrip />;
  const id = params.get('trip');
  if (id === null) return <ProcurementDashboard />;
  return <VisibleTrip tripId={id}>{trip =>
    trip.settlementFrozen || !['PUBLISHED', 'IN_PROGRESS'].includes(trip.status)
      ? <Navigate replace to={`/admin/trips/${trip.id}?${params}`} />
      : <ProcurementDashboard fixedTrip={trip} />
  }</VisibleTrip>;
}
