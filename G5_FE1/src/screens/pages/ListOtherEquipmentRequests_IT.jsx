import {useEffect, useState} from 'react';
import {ArrowUpRight, Search} from 'lucide-react';
import {api} from '../../api';
import {AdminLoading, AdminMessage, AdminPage, AdminPagination, formatTime} from '../../admin/AdminUI';
import {dashboardRoles} from '../../roles';
import {canScreen, otherEquipmentStatuses, otherEquipmentFilters, otherEquipmentPath, otherEquipmentTypes, screenPath, screens} from '../access';
import EquipmentRequestNavigation from '../EquipmentRequestNavigation';
import {EquipmentRequestBadge} from './ListEquipmentRequest_IT';

const code = 'ListOtherEquipmentRequests_IT';
const columns = ['Yêu cầu', 'Học viên / lớp', 'Loại yêu cầu', 'Thiết bị / số lượng', 'Ngày tạo', 'Trạng thái', 'Thao tác'];

export default function ListOtherEquipmentRequests_IT({user, functions, onNavigate, onLogout, initialNotice}) {
 const {q, page, status, type} = otherEquipmentFilters(new URLSearchParams(window.location.search));
 const [search, setSearch] = useState(q);
 const [data, setData] = useState(null);
 const [loading, setLoading] = useState(true);
 const [error, setError] = useState('');
 const [revision, setRevision] = useState(0);
 const {description} = screens[code];
 const canOpen = canScreen('EquipmentRequestDetail_IT', user, functions);
 const viewPath = (values = {}) => otherEquipmentPath(new URLSearchParams({equipmentSearch: q, equipmentPage: page,
  equipmentStatus: status, equipmentType: type, ...values}));
 const openRequest = id => onNavigate(screenPath('EquipmentRequestDetail_IT', id) + '?' + viewPath().split('?')[1]);

 useEffect(() => setSearch(q), [q]);
 useEffect(() => {
  const controller = new AbortController();
  setLoading(true);
  setError('');
  api('/api/workspace/equipment-request-folders/other-requests?' + new URLSearchParams({q, page, status, type}), {signal: controller.signal})
   .then(result => {if (!controller.signal.aborted) setData(result);})
   .catch(cause => {
    if (!controller.signal.aborted) {
     if (cause.status === 401) onLogout();
     else setError(cause.message);
    }
   }).finally(() => {if (!controller.signal.aborted) setLoading(false);});
  return () => controller.abort();
 }, [q, page, status, type, revision, onLogout]);

 return <AdminPage title={screens.ListEquipmentRequest_IT.title} description={description} eyebrow={dashboardRoles[user.role]?.category} code={code}>
  <AdminMessage notice={initialNotice}/>
  <EquipmentRequestNavigation activeCode={code} user={user} functions={functions} onNavigate={onNavigate}/>
  <section className="admin-card admin-list-card equipment-folders" aria-labelledby="other-equipment-heading">
   <header className="admin-card-heading"><div><h2 id="other-equipment-heading">Danh sách yêu cầu</h2>
    {data && !loading && !error && <p>{Number(data.total).toLocaleString('vi-VN')} yêu cầu theo bộ lọc</p>}
   </div></header>
   <form className="equipment-folder-filters equipment-other-filters" onSubmit={event => {
    event.preventDefault(); onNavigate(viewPath({equipmentSearch: search.trim(), equipmentPage: 0}));
   }}>
    <label className="equipment-folder-search"><Search size={16} aria-hidden="true"/>
     <input type="search" aria-label="Tìm học viên, lớp hoặc yêu cầu" placeholder="Tìm học viên, lớp hoặc yêu cầu…"
      maxLength={200} value={search} onChange={event => setSearch(event.target.value)}/>
    </label>
    <select aria-label="Loại yêu cầu" value={type} onChange={event => onNavigate(viewPath({equipmentType: event.target.value, equipmentPage: 0}))}>
     <option value="">Tất cả loại yêu cầu</option>
     {Object.entries(otherEquipmentTypes).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
    </select>
    <select aria-label="Trạng thái" value={status} onChange={event => onNavigate(viewPath({equipmentStatus: event.target.value, equipmentPage: 0}))}>
     <option value="">Tất cả trạng thái</option>
     {Object.entries(otherEquipmentStatuses).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
    </select>
    <button type="submit" className="admin-secondary">Tìm kiếm</button>
   </form>
   {loading || error ? <AdminLoading error={error} onRetry={() => setRevision(value => value + 1)}/>
    : !data?.items?.length ? <div className="admin-empty">Không có yêu cầu phù hợp.</div>
    : <div className="admin-table-scroll"><table className="admin-table equipment-learner-requests">
     <thead><tr>{columns.map(column => <th scope="col" key={column}>{column}</th>)}</tr></thead>
     <tbody>{data.items.map(request => <tr key={request.id}>
      <td><strong>{request.title}</strong></td>
      <td>{request.studentName || 'Chưa gắn học viên'}<small>{[request.studentCode, request.classCode].filter(Boolean).join(' · ') || 'Chưa gắn lớp'}</small></td>
      <td>{otherEquipmentTypes[request.requestType] || otherEquipmentTypes.LEGACY}</td>
      <td>{request.groupName || 'Chưa chọn'}<small>Số lượng {request.quantity}</small></td>
      <td>{formatTime(request.createdAt)}</td>
      <td><EquipmentRequestBadge request={request} highlightHandover/></td>
      <td><div className="equipment-folder-actions">
       {canOpen && <button type="button" className="admin-text-button" onClick={() => openRequest(request.id)}>
        <ArrowUpRight size={14} aria-hidden="true"/>Xem yêu cầu</button>}
      </div></td>
     </tr>)}</tbody>
    </table></div>}
   {!loading && !error && data && (data.totalPages > 1 || page > 0) &&
    <AdminPagination page={data.page} total={data.total} size={data.size} totalPages={data.totalPages}
     onPage={nextPage => onNavigate(viewPath({equipmentPage: nextPage}))}/>}
  </section>
 </AdminPage>;
}
