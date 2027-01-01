import { Grid } from 'antd';
import { Navigate, useNavigate, useSearchParams } from 'react-router-dom';
import { VisibleTrip } from './TripDetail';
import MobileWorkNav, { editableTrip, workTarget } from './MobileWorkNav';
import PickingMaster from './PickingMaster';

export default function PickingRoute() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const screens = Grid.useBreakpoint();
  if (screens.md === undefined) return null;
  if (screens.md) return <PickingMaster />;
  const id = params.get('trip');
  if (id === null) return <Navigate replace to={workTarget(params, 'pick')} />;
  return <VisibleTrip tripId={id}>{(trip, choices) => editableTrip(trip) ? <>
    <PickingMaster key={trip.id} scope={{ trip, choices, select: next => {
      const target = choices.find(row => row.id === next);
      if (target) navigate(workTarget(params, 'pick', target));
    } }} />
    <MobileWorkNav trip={trip} active="pick" />
  </> : <Navigate replace to={workTarget(params, 'pick', trip)} />}</VisibleTrip>;
}
