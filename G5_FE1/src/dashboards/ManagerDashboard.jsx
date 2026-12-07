import {BookOpen, Users} from 'lucide-react';
import {DashboardIntro, DashboardPage, RecordPanel, StatsGrid} from './DashboardUI';
import {canScreen, screenPath} from '../screens/access';

export default function ManagerDashboard({data, onNavigate, user, functions = []}) {
  const canListClasses = canScreen('ListClass', user, functions);
  const panel = data.panels?.find(entry => entry.key === 'classes');
  const stats = data.stats?.filter(metric => ['classes', 'students'].includes(metric.key));
  return <DashboardPage data={data} className="dash-manager">
    <DashboardIntro eyebrow="QUẢN LÝ HỌC VIÊN" title="Quản lý lớp học"
      description="Xem giảng viên, hồ sơ, điểm và điểm danh theo từng lớp."
      action={canListClasses ? 'Xem danh sách lớp' : undefined}
      icon={BookOpen} onAction={() => onNavigate(screenPath('ListClass'))}/>
    <StatsGrid stats={stats} icons={[BookOpen, Users]}/>
    <RecordPanel panel={panel}/>
  </DashboardPage>;
}
