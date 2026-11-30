import {useEffect, useRef, useState} from 'react';
import {ArrowLeft, ArrowUpRight, Check, ChevronRight, Folder, FolderOpen, RefreshCw, Search} from 'lucide-react';
import {api} from '../../api';
import {AdminDialog, AdminLoading, AdminMessage, AdminPage, AdminPagination, AdminStats, formatTime} from '../../admin/AdminUI';
import {dashboardRoles} from '../../roles';
import {canScreen, equipmentRequestFolderPath, screenPath, screens} from '../access';
import '../equipment-request-folders.css';
import '../equipment-request-navigation.css';

const screen = 'ListEquipmentRequest_IT';
const endpoint = '/api/workspace/equipment-request-folders';
const unassigned = 'unassigned';
const requestStates = {
 NEW: 'Chờ tiếp nhận',
 PREPARING: 'Đã tiếp nhận',
 READY: 'Sẵn sàng bàn giao',
 DELIVERED: 'Đã bàn giao',
 REJECTED: 'Từ chối',
};
const handoverStages = {HANDOVER: 'Chờ bàn giao', DELIVERED: 'Đã bàn giao', ALL: 'Tất cả'};
const awaitingHandover = request => ['PREPARING', 'READY'].includes(request.status);
const quantity = value => Number(value || 0).toLocaleString('vi-VN');

export default function ListEquipmentRequest_IT(props) {
 const params = new URLSearchParams(window.location.search);
 const folderParams = new URLSearchParams(equipmentRequestFolderPath(params.get('folder'), params).split('?')[1]);
 const id = folderParams.get('folder') || '';
 const handover = folderParams.get('equipmentView') === 'handover';
 return <EquipmentFolders key={`${id}:${handover}`} folderId={id} folderParams={folderParams} handover={handover} {...props}/>;
}

function handoverPath(folderId, {stage = 'HANDOVER', search = '', page = 0, learner} = {}) {
 const params = new URLSearchParams({equipmentView: 'handover', equipmentStage: stage, equipmentSearch: search, equipmentPage: page});
 if (learner) params.set('equipmentLearner', learner);
 return equipmentRequestFolderPath(folderId, params);
}

function RequestBadge({request}) {
 const tone = request.status === 'NEW' ? ' is-warning' : request.status === 'REJECTED' ? ' is-danger' : '';
 return <span className={`admin-badge${tone}`}>{requestStates[request.status] || request.status}</span>;
}

function FolderNavigation({folderId, handover, busy, onNavigate}) {
 const stages = [
  {label: 'Tiếp nhận yêu cầu', href: equipmentRequestFolderPath(folderId), active: !handover},
  {label: 'Bàn giao theo học viên', href: handoverPath(folderId), active: handover},
 ];
 return <nav className="equipment-request-navigation" aria-label="Các bước xử lý yêu cầu thiết bị">
  {stages.map(({label, href, active}) => <a key={href} href={href} aria-current={active ? 'page' : undefined} aria-disabled={busy || undefined}
   onClick={event => {
    if (busy) {event.preventDefault(); return;}
    if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    if (!active) onNavigate(href);
   }}>{label}</a>)}
 </nav>;
}

function LearnerHandoverList({learners, focusId, canHandover, canOpenRequest, canViewReceipt, onOpen}) {
 const focusSummary = useRef(null);
 useEffect(() => {
  if (!focusId) return;
  focusSummary.current?.focus({preventScroll: true});
  focusSummary.current?.scrollIntoView({block: 'nearest'});
 }, [focusId]);

 return <div className="equipment-learners">{learners.map(learner => {
  const focused = String(learner.studentId) === focusId;
  return <details className="equipment-learner" key={learner.studentId} open={focused || learners.length === 1 || undefined}>
   <summary ref={focused ? focusSummary : null}>
    <ChevronRight size={18} aria-hidden="true"/>
    <span className="equipment-learner-identity"><strong>{learner.studentName}</strong><small>{learner.studentCode}</small></span>
    <span>{quantity(learner.requests.length)} yêu cầu</span>
   </summary>
   <div className="admin-table-scroll"><table className="admin-table equipment-learner-requests" aria-label={`Yêu cầu thiết bị của ${learner.studentName}`}>
    <thead><tr>{['Yêu cầu','Loại thiết bị','Đã bàn giao','Trạng thái','Thao tác'].map(label => <th key={label} scope="col">{label}</th>)}</tr></thead>
    <tbody>{learner.requests.map(request => <tr key={request.id}>
     <td><strong>{request.title}</strong><small>{formatTime(request.createdAt)}</small></td>
     <td>{request.groupName || 'Chưa chọn'}</td>
     <td><span title="Số thiết bị đã bàn giao trên số thiết bị yêu cầu">{quantity(request.deliveredQuantity)} / {quantity(request.quantity)}</span></td>
     <td><RequestBadge request={request}/></td>
     <td><div className="equipment-folder-actions">
      {canHandover && awaitingHandover(request) && <button type="button" className="admin-secondary"
       onClick={() => onOpen('AssetHandover', request.id, learner.studentId)}>Chuẩn bị bàn giao</button>}
      {canViewReceipt && request.receiptId && <button type="button" className="admin-text-button"
       onClick={() => onOpen('AssetHandover_Receipt', request.receiptId, learner.studentId)}>Biên bản bàn giao<ArrowUpRight size={14}/></button>}
      {canOpenRequest && <button type="button" className="admin-text-button"
       onClick={() => onOpen('EquipmentRequestDetail_IT', request.id, learner.studentId)}>Xem yêu cầu<ArrowUpRight size={14}/></button>}
     </div></td>
    </tr>)}</tbody>
   </table></div>
  </details>;
 })}</div>;
}

function EquipmentFolders({folderId, folderParams, handover, user, functions = [], onNavigate, onLogout, onChanged, initialNotice}) {
 const [data, setData] = useState(null);
 const [loading, setLoading] = useState(true);
 const [failure, setFailure] = useState('');
 const handoverSearch = folderParams.get('equipmentSearch') || '';
 const stage = folderParams.get('equipmentStage') || 'HANDOVER';
 const focusId = folderParams.get('equipmentLearner');
 const [search, setSearch] = useState(handoverSearch);
 const [intakeQuery, setQuery] = useState('');
 const [status, setStatus] = useState(folderId && !handover ? 'NEW' : '');
 const [intakePage, setPage] = useState(0);
 const [revision, setRevision] = useState(0);
 const [pending, setPending] = useState(null);
 const [saving, setSaving] = useState(false);
 const [actionError, setActionError] = useState('');
 const [actionConflict, setActionConflict] = useState(false);
 const mutation = useRef(null);
 const folder = data?.folder;
 const inventory = data?.inventory;
 const canOpenRequest = canScreen('EquipmentRequestDetail_IT', user, functions);
 const canHandover = canScreen('AssetHandover', user, functions);
 const canViewReceipt = canScreen('AssetHandover_Receipt', user, functions);
 const path = folderId ? endpoint + '/' + encodeURIComponent(folderId) : endpoint;
 const busy = loading || saving;
 const query = handover ? handoverSearch : intakeQuery;
 const page = handover ? Number(folderParams.get('equipmentPage') || 0) : intakePage;
 const filter = handover ? stage : status;

 useEffect(() => () => mutation.current?.abort(), []);
 useEffect(() => {if (handover) setSearch(handoverSearch);}, [handover, handoverSearch]);
 useEffect(() => {
  const controller = new AbortController();
  const params = new URLSearchParams({q: query, page});
  if (handover) params.set('stage', filter);
  else if (folderId && filter) params.set('status', filter);
  setLoading(true);
  setFailure('');
  api(path + (handover ? '/learners' : '') + '?' + params, {signal: controller.signal}).then(result => {
   if (!controller.signal.aborted) setData(result);
  }).catch(error => {
   if (controller.signal.aborted) return;
   if (error.status === 401) onLogout();
   else setFailure(error.message);
  }).finally(() => {
   if (!controller.signal.aborted) setLoading(false);
  });
  return () => controller.abort();
 }, [folderId, handover, path, page, query, filter, revision, onLogout]);
 useEffect(() => {
  if (handover && !loading && !failure && page > 0 && data?.page === page && page >= data.totalPages) {
   onNavigate(handoverPath(folderId, {stage, search: query, page: Math.max(0, data.totalPages - 1), learner: focusId}), {replace: true});
  }
 }, [handover, loading, failure, page, data, folderId, stage, query, focusId, onNavigate]);

 function changeFilters(event) {
  event.preventDefault();
  if (handover) {
   onNavigate(handoverPath(folderId, {stage, search: search.trim()}));
   return;
  }
  setQuery(search.trim());
  setPage(0);
 }

 function reload() {
  setLoading(true);
  setRevision(value => value + 1);
 }

 function showConfirmation() {
  setActionError('');
  setActionConflict(false);
  setPending({pendingCount: inventory.pendingCount, pendingToken: inventory.pendingToken});
 }

 async function acceptFolder(event) {
  event.preventDefault();
  if (mutation.current || pending === null || actionConflict) return;
  const controller = new AbortController();
  mutation.current = controller;
  setSaving(true);
  setActionError('');
  try {
   const result = await api(path + '/accept', {
    method: 'POST', body: JSON.stringify(pending), signal: controller.signal,
   });
   if (controller.signal.aborted) return;
   setPending(null);
   const message = result.notice || `Đã tiếp nhận ${quantity(result.acceptedCount)} yêu cầu.`;
   onChanged?.();
   onNavigate(handoverPath(folderId), {notice: message});
  } catch (error) {
   if (controller.signal.aborted) return;
   if (error.status === 401) onLogout();
   else {
    setActionError(error.message);
    setActionConflict(error.status === 409);
   }
  } finally {
   if (!controller.signal.aborted) {
    mutation.current = null;
    setSaving(false);
   }
  }
 }

 const listingUrl = equipmentRequestFolderPath();
 function openRequest(target, requestId, learner) {
  const folderUrl = handover ? handoverPath(folderId, {stage, search: query, page, learner}) : equipmentRequestFolderPath(folderId);
  onNavigate(screenPath(target, requestId) + new URL(folderUrl, window.location.origin).search);
 }
 function changePage(nextPage) {
  if (handover) onNavigate(handoverPath(folderId, {stage, search: query, page: nextPage}));
  else setPage(nextPage);
 }
 const folderName = folderId === unassigned ? 'Chưa gắn lớp' : folder?.className;

 return <AdminPage title={screens[screen].title} description="Tiếp nhận theo lớp và bàn giao thiết bị cho từng học viên."
  eyebrow={dashboardRoles[user.role]?.category} code={screen}>
  <AdminMessage notice={initialNotice}/>
  {!folderId && data?.stats?.length === 4 &&
   <AdminStats labels={data.stats.map(metric => metric.label)} values={data.stats.map(metric => metric.value)}/>}
  {folderId && <button type="button" className="admin-text-button equipment-folder-back" disabled={saving}
   onClick={() => onNavigate(listingUrl)}><ArrowLeft size={16}/>Danh sách thư mục lớp</button>}
  {folderId && folderId !== unassigned && <FolderNavigation folderId={folderId} handover={handover} busy={saving} onNavigate={onNavigate}/>}
  <section className="admin-card admin-list-card equipment-folders" aria-labelledby="equipment-folders-heading">
   <header className="admin-card-heading">
    <div><h2 id="equipment-folders-heading">{folderId ? folderName || 'Thư mục lớp' : 'Thư mục theo lớp'}</h2>
     {folder && <p>{[folder.classCode, `${quantity(folder.pending)} chờ tiếp nhận`,
      `${quantity(folder.accepted)} chờ bàn giao`, `${quantity(folder.delivered)} đã bàn giao`].filter(Boolean).join(' · ')}</p>}
    </div>
    {!handover && folder?.pending > 0 && folderId !== unassigned && canOpenRequest &&
     <button type="button" onClick={showConfirmation} disabled={busy || Boolean(failure) || !inventory?.canAccept || !inventory?.pendingToken}>Tiếp nhận thư mục</button>}
   </header>
   {!handover && folder?.pending > 0 && !loading && !failure && <div className="equipment-folder-stock">
    {folderId === unassigned ? <p>Yêu cầu cũ chưa gắn lớp. Mở từng yêu cầu để kiểm tra.</p> : <>
     {inventory?.missingTypeCount > 0 && <p className="field-error">{quantity(inventory.missingTypeCount)} yêu cầu chưa có loại thiết bị.</p>}
     {inventory?.missingStudentCount > 0 && <p className="field-error">{quantity(inventory.missingStudentCount)} yêu cầu chưa gắn học viên.</p>}
     {inventory?.shortages?.length > 0 && <ul className="field-error">
      {inventory.shortages.map((item, index) => <li key={item.id || index}>{item.name} · Cần {quantity(item.required)}, còn {quantity(item.available)}</li>)}
     </ul>}
     <button type="button" className="admin-text-button" disabled={saving} onClick={reload}><RefreshCw size={14}/>Kiểm tra lại tồn kho</button>
    </>}
   </div>}
   <form className="equipment-folder-filters" onSubmit={changeFilters}>
    <label className="equipment-folder-search"><Search size={16} aria-hidden="true"/>
     <input type="search" aria-label={folderId ? 'Tìm học viên hoặc yêu cầu' : 'Tìm mã hoặc tên lớp'}
      placeholder={folderId ? 'Tìm học viên hoặc yêu cầu…' : 'Tìm mã hoặc tên lớp…'} value={search}
      maxLength={200} onChange={event => setSearch(event.target.value)} disabled={saving}/>
    </label>
    {handover ? <select aria-label="Trạng thái bàn giao" value={stage} disabled={saving}
     onChange={event => onNavigate(handoverPath(folderId, {stage: event.target.value, search: query}))}>
     {Object.entries(handoverStages).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
    </select> : Boolean(folderId) && <select aria-label="Lọc trạng thái" value={status} disabled={saving}
     onChange={event => {setStatus(event.target.value);setPage(0);}}>
     <option value="">Tất cả trạng thái</option>
     {Object.entries(requestStates).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
    </select>}
    <button type="submit" className="admin-secondary" disabled={saving}>Tìm kiếm</button>
   </form>
   {loading || failure ? <AdminLoading error={failure} onRetry={reload}/>
    : !data?.items?.length ? <div className="admin-empty">{handover ? 'Không có học viên phù hợp.' : folderId ? 'Không có yêu cầu phù hợp.' : 'Chưa có thư mục lớp phù hợp.'}</div>
    : handover ? <LearnerHandoverList learners={data.items} focusId={focusId} canHandover={canHandover}
     canOpenRequest={canOpenRequest} canViewReceipt={canViewReceipt} onOpen={openRequest}/>
    : folderId ? <div className="admin-table-scroll"><table className="admin-table equipment-learner-requests">
     <thead><tr>{['Học viên','Yêu cầu','Loại thiết bị','Số lượng','Ngày tạo','Trạng thái','Thao tác'].map(label => <th key={label} scope="col">{label}</th>)}</tr></thead>
     <tbody>{data.items.map(request => <tr key={request.id}>
      <td><strong>{request.studentName || 'Chưa gắn học viên'}</strong>{request.studentCode && <small>{request.studentCode}</small>}</td>
      <td>{request.title}</td><td>{request.groupName || 'Chưa chọn'}</td><td>{quantity(request.quantity)}</td>
      <td>{formatTime(request.createdAt)}</td>
      <td><RequestBadge request={request}/></td>
      <td><div className="equipment-folder-actions">
       {canOpenRequest && <button type="button" className="admin-text-button" onClick={() => openRequest('EquipmentRequestDetail_IT', request.id)}>Xem chi tiết<ArrowUpRight size={14}/></button>}
      </div></td>
     </tr>)}</tbody>
    </table></div>
    : <ul className="equipment-folder-list">{data.items.map(item => <li key={item.id}>
     <i className="equipment-folder-icon"><Folder size={22} aria-hidden="true"/></i>
     <div className="equipment-folder-name"><strong>{item.id === unassigned ? 'Chưa gắn lớp' : item.className || item.classCode}</strong>
      {item.classCode && <small>{item.classCode}</small>}</div>
     <dl className="equipment-folder-counts">
      <div><dt>Yêu cầu</dt><dd>{quantity(item.total)}</dd></div>
      <div><dt>Chờ tiếp nhận</dt><dd>{quantity(item.pending)}</dd></div>
      <div><dt>Chờ bàn giao</dt><dd>{quantity(item.accepted)}</dd></div>
      <div><dt>Đã bàn giao</dt><dd>{quantity(item.delivered)}</dd></div>
     </dl>
     <button type="button" className="admin-secondary" onClick={() => onNavigate(equipmentRequestFolderPath(item.id))}
      aria-label={`Mở thư mục ${item.classCode || item.className || 'chưa gắn lớp'}`}><FolderOpen size={16}/>Mở thư mục</button>
    </li>)}</ul>}
   {!loading && !failure && data && (data.totalPages > 1 || data.page > 0) &&
    <AdminPagination page={data.page} total={data.total} totalPages={data.totalPages} size={data.size || 25} onPage={changePage}/>}
  </section>
  {pending !== null && <AdminDialog title="Tiếp nhận yêu cầu của lớp" busy={saving} onClose={() => setPending(null)}>
   <form className="admin-dialog-body" onSubmit={acceptFolder}>
    <AdminMessage error={actionError}/>
    <p>Tiếp nhận <strong>{quantity(pending.pendingCount)} yêu cầu</strong> đang chờ của {folder.classCode || folderName}.</p>
    <p className="admin-muted">Sau khi tiếp nhận, mở từng học viên để chuẩn bị bàn giao.</p>
    <div className="admin-dialog-actions">
     <button type="button" className="admin-secondary" data-initial-focus onClick={() => setPending(null)} disabled={saving}>Hủy</button>
     {actionConflict ? <button type="button" onClick={() => {setPending(null);reload();}}>Tải lại thư mục</button>
      : <button type="submit" disabled={saving}><Check size={16}/>{saving ? 'Đang tiếp nhận…' : 'Xác nhận tiếp nhận'}</button>}
    </div>
   </form>
  </AdminDialog>}
 </AdminPage>;
}
