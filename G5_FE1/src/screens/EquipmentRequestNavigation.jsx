import {canScreen, equipmentRecoveryTitle, screenPath, screenTitle} from './access';
import './equipment-request-navigation.css';

const lecturerTabs = [{code: 'ListEquipmentRequest'}, {code: 'InitialEquipmentRequests'}];
const supportTabs = [
  {code: 'ListEquipmentRequest_IT', label: 'Cấp ban đầu'},
  {code: 'ListOtherEquipmentRequests_IT', label: 'Yêu cầu khác'},
];
const recoveryTabs = [
  {code: 'ListAssetRecovery', label: 'Trả & thu hồi'},
  {code: 'ListAssetIncident', label: 'Hỏng, mất & bồi thường'},
];

export default function EquipmentRequestNavigation({activeCode, user, functions, onNavigate}) {
  const tabs = user.role === 'IT_SUPPORT' ? supportTabs : lecturerTabs;
  const title = user.role === 'IT_SUPPORT' ? 'Tiếp nhận yêu cầu thiết bị' : 'Yêu cầu cấp thiết bị';
  return <EquipmentTabs {...{tabs, title, activeCode, user, functions, onNavigate}}/>;
}

export function EquipmentRecoveryNavigation(props) {
  return <EquipmentTabs tabs={recoveryTabs} title={equipmentRecoveryTitle} {...props}/>;
}

function EquipmentTabs({tabs, title, activeCode, user, functions, onNavigate}) {
  const available = tabs.filter(({code}) => canScreen(code, user, functions));
  if (available.length < 2) return null;

  return <nav className="equipment-request-navigation" aria-label={title}>
    {available.map(({code, label}) => {
      const href = screenPath(code);
      const active = code === activeCode;
      return <a key={code} href={href} aria-current={active ? 'page' : undefined} onClick={event => {
        if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
        event.preventDefault();
        if (!active) onNavigate(href);
      }}>{label || screenTitle(code, user)}</a>;
    })}
  </nav>;
}
