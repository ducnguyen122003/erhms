import {useEffect, useRef, useState} from 'react';
import {ArrowLeft, ArrowUpRight, Check, ChevronRight, Download, FileText, Folder, FolderOpen, RefreshCw, Search} from 'lucide-react';
import {api} from '../../api';
import {AdminDialog, AdminLoading, AdminMessage, AdminPage, AdminPagination, AdminStats, formatTime} from '../../admin/AdminUI';
import {dashboardRoles} from '../../roles';
import {canScreen, equipmentRequestFolderPath, equipmentRequestStatuses, otherEquipmentTypes, screenPath, screens} from '../access';
import {downloadBlob} from '../downloadBlob';
import EquipmentRequestNavigation from '../EquipmentRequestNavigation';
import {statuses} from '../definitions';
import {equipmentRequestDisplayStatus} from '../equipmentReplacement';
import {selectableRequest, selectionShortages} from '../equipmentFolderSelection.js';
import '../equipment-request-folders.css';

const screen = 'ListEquipmentRequest_IT';
const endpoint = '/api/workspace/equipment-request-folders';
const unassigned = 'unassigned';
const handoverStages = {HANDOVER: 'Chờ bàn giao', DELIVERED: 'Đã bàn giao', ALL: 'Tất cả'};
const quantity = value => Number(value || 0).toLocaleString('vi-VN');

export default function ListEquipmentRequest_IT(props) {
 const params = new URLSearchParams(window.location.search);
 const legacyHandover = params.get('equipmentView') === 'handover' && params.get('folder') !== unassigned;
 const destination = legacyHandover ? equipmentRequestFolderPath(params.get('folder'), params) : '';
 useEffect(() => {if (destination) props.onNavigate(destination, {replace: true, notice: props.initialNotice});}, [destination, props.onNavigate, props.initialNotice]);
 return destination ? <AdminLoading/> : <EquipmentFolderPage {...props}/>;
}

export function EquipmentFolderPage({handover = false, ...props}) {
 const params = new URLSearchParams(window.location.search);
 if (handover) params.set('equipmentView', 'handover');
 const folderParams = new URLSearchParams(equipmentRequestFolderPath(params.get('folder'), params).split('?')[1]);
 const id = handover && folderParams.get('folder') === unassigned ? '' : folderParams.get('folder') || '';
 return <EquipmentFolders key={`${id}:${handover}`} folderId={id} folderParams={folderParams} handover={handover} {...props}/>;
}

function handoverPath(folderId, {stage = 'HANDOVER', search = '', page = 0, learner} = {}) {
 const params = new URLSearchParams({equipmentView: 'handover', equipmentStage: stage, equipmentSearch: search, equipmentPage: page});
 if (learner) params.set('equipmentLearner', learner);
 return equipmentRequestFolderPath(folderId, params);
}

export function EquipmentRequestBadge({request, highlightHandover = false}) {
 const status = equipmentRequestDisplayStatus(request);
 if (status !== request.status) {
  return <span className="admin-badge is-warning">{statuses[status]}</span>;
 }
 if (highlightHandover && request.classId && request.studentId && ['PREPARING', 'READY'].includes(request.status)) {
  return <span className="admin-badge is-warning">Cần bàn giao thiết bị</span>;
 }
 const tone = request.status === 'NEW' ? ' is-warning' : request.status === 'REJECTED' ? ' is-danger' : '';
 return <span className={`admin-badge${tone}`}>{equipmentRequestStatuses[request.status] || request.status}</span>;
}

function SelectAllRequests({rows, selected, disabled, onChange}) {
 const ref = useRef(null), count = rows.filter(row => selected.has(row.id)).length;
 useEffect(() => {if (ref.current) ref.current.indeterminate = count > 0 && count < rows.length;}, [count, rows.length]);
 return <input ref={ref} type="checkbox" aria-label="Chọn tất cả yêu cầu chờ tiếp nhận trên trang" disabled={disabled || !rows.length}
  checked={rows.length > 0 && count === rows.length} onChange={event => onChange(event.target.checked)}/>;
}

function LearnerHandoverList({learners, focusId, canOpenRequest, canViewReceipt, onOpen}) {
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
     <td><strong>{request.title}</strong><small>{request.requestType === 'INITIAL' ? 'Cấp ban đầu' : otherEquipmentTypes[request.requestType] || otherEquipmentTypes.LEGACY}</small>
      {request.handoverDocumentNumber && <small>Số biên bản {String(request.handoverDocumentYear).slice(-2)}{String(request.handoverDocumentNumber).padStart(4, '0')}/BBBG-BK</small>}
     </td>
     <td>{request.groupName || 'Chưa chọn'}</td>
     <td><span title="Số thiết bị đã bàn giao trên số thiết bị yêu cầu">{quantity(request.deliveredQuantity)} / {quantity(request.quantity)}</span></td>
     <td><EquipmentRequestBadge request={request} highlightHandover/></td>
     <td><div className="equipment-folder-actions">
      {canViewReceipt && request.receiptId && <button type="button" className="admin-text-button"
       onClick={() => onOpen('AssetHandover_Receipt', request.receiptId, learner.studentId)}><FileText size={14} aria-hidden="true"/>Biên bản bàn giao</button>}
      {canOpenRequest && <button type="button" className="admin-text-button"
       onClick={() => onOpen('EquipmentRequestDetail_IT', request.id, learner.studentId)}><ArrowUpRight size={14} aria-hidden="true"/>Xem yêu cầu</button>}
     </div></td>
    </tr>)}</tbody>
   </table></div>
  </details>;
 })}</div>;
}

function EquipmentFolders({folderId, folderParams, handover, user, functions = [], onNavigate, onLogout, onChanged, initialNotice}) {
 const learnerView = handover && Boolean(folderId);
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
 const [selected, setSelected] = useState(() => new Map());
 const [notice, setNotice] = useState('');
 const [saving, setSaving] = useState(false);
 const [actionError, setActionError] = useState('');
 const [actionConflict, setActionConflict] = useState(false);
 const [exporting, setExporting] = useState(false);
 const [exportError, setExportError] = useState('');
 const mutation = useRef(null);
 const exportRequest = useRef(null);
 const folder = data?.folder;
 const inventory = data?.inventory;
 const canOpenRequest = canScreen('EquipmentRequestDetail_IT', user, functions);
 const canHandover = canScreen('AssetHandover', user, functions);
 const canViewReceipt = canScreen('AssetHandover_Receipt', user, functions);
 const canSelect = !handover && Boolean(folderId) && folderId !== unassigned && canOpenRequest;
 const selectableRows = canSelect ? (data?.items || []).filter(selectableRequest) : [];
 const chosen = [...selected.values()];
 const selectionShortage = selectionShortages(chosen, inventory?.stock);
 const path = folderId ? endpoint + '/' + encodeURIComponent(folderId) : handover ? endpoint + '/handover-folders' : endpoint;
 const busy = loading || saving;
 const query = learnerView ? handoverSearch : intakeQuery;
 const page = learnerView ? Number(folderParams.get('equipmentPage') || 0) : intakePage;
 const filter = learnerView ? stage : status;

 useEffect(() => () => {mutation.current?.abort();exportRequest.current?.abort();}, []);
 useEffect(() => {if (learnerView) setSearch(handoverSearch);}, [learnerView, handoverSearch]);
 useEffect(() => {
  const controller = new AbortController();
  const params = new URLSearchParams({q: query, page});
  if (learnerView) params.set('stage', filter);
  else if (folderId && filter) params.set('status', filter);
  setLoading(true);
  setFailure('');
  api(path + (learnerView ? '/learners' : '') + '?' + params, {signal: controller.signal}).then(result => {
   if (!controller.signal.aborted) {setData(result);setSelected(new Map());}
  }).catch(error => {
   if (controller.signal.aborted) return;
   if (error.status === 401) onLogout();
   else setFailure(error.message);
  }).finally(() => {
   if (!controller.signal.aborted) setLoading(false);
  });
  return () => controller.abort();
 }, [folderId, learnerView, path, page, query, filter, revision, onLogout]);
 useEffect(() => {
  if (learnerView && !loading && !failure && page > 0 && data?.page === page && page >= data.totalPages) {
   onNavigate(handoverPath(folderId, {stage, search: query, page: Math.max(0, data.totalPages - 1), learner: focusId}), {replace: true});
  }
 }, [learnerView, loading, failure, page, data, folderId, stage, query, focusId, onNavigate]);

 function changeFilters(event) {
  event.preventDefault();
  if (learnerView) {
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

 async function exportDocuments() {
  if (exportRequest.current || busy || failure || !data?.total) return;
  const controller = new AbortController();
  exportRequest.current = controller;
  setExportError('');
  setExporting(true);
  try {
   const params = new URLSearchParams({stage, q: query});
   const blob = await api(path + '/handover-documents?' + params, {method: 'POST', responseType: 'blob', signal: controller.signal});
   if (!controller.signal.aborted) {
    downloadBlob(blob, 'bien-ban-thiet-bi-' + folder.classCode.replace(/[^a-zA-Z0-9._-]/g, '-') + '.zip');
    setRevision(value => value + 1);
   }
  } catch (error) {
   if (controller.signal.aborted) return;
   if (error.status === 401) onLogout();
   else setExportError(error.message);
  } finally {
   if (!controller.signal.aborted) {
    exportRequest.current = null;
    setExporting(false);
   }
  }
 }

 function toggle(request, checked) {
  setSelected(current => {const next = new Map(current);if (checked) next.set(request.id, request); else next.delete(request.id);return next;});
 }

 function showConfirmation() {
  setActionError('');
  setActionConflict(false);
  setNotice('');
  setPending(chosen);
 }

 async function acceptSelected(event) {
  event.preventDefault();
  if (mutation.current || !pending?.length || actionConflict) return;
  const controller = new AbortController();
  mutation.current = controller;
  setSaving(true);
  setActionError('');
  try {
   const result = await api(path + '/accept-requests', {
    method: 'POST', body: JSON.stringify({requests: pending.map(request => ({id: request.id, version: request.version}))}), signal: controller.signal,
   });
   if (controller.signal.aborted) return;
   const message = result.notice || `Đã tiếp nhận ${quantity(result.acceptedCount)} yêu cầu.`;
   const everything = Number(result.acceptedCount) >= Number(folder?.pending || 0);
   setPending(null);
   onChanged?.();
   // Once nothing is left to accept, continue with the class handover as before.
   if (everything) onNavigate(handoverPath(folderId), {notice: message});
   else {setNotice(message);reload();}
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

 const currentScreen = handover ? 'EquipmentHandoverDashboard' : screen;
 const listingUrl = screenPath(currentScreen);
 function openRequest(target, requestId, learner) {
  const folderUrl = handover ? handoverPath(folderId, {stage, search: query, page, learner}) : equipmentRequestFolderPath(folderId);
  onNavigate(screenPath(target, requestId) + new URL(folderUrl, window.location.origin).search);
 }
 function changePage(nextPage) {
  if (learnerView) onNavigate(handoverPath(folderId, {stage, search: query, page: nextPage}));
  else setPage(nextPage);
 }
 const folderName = folderId === unassigned ? 'Chưa gắn lớp' : folder?.className;

 return <AdminPage title={screens[currentScreen].title} description={screens[currentScreen].description}
  eyebrow={dashboardRoles[user.role]?.category} code={currentScreen}>
  <AdminMessage notice={notice || initialNotice}/>
  {!handover && <EquipmentRequestNavigation activeCode={screen} user={user} functions={functions} onNavigate={onNavigate}/>}
  {!folderId && data?.stats?.length === 4 &&
   <AdminStats labels={data.stats.map(metric => metric.label)} values={data.stats.map(metric => metric.value)}/>}
  {folderId && <button type="button" className="admin-text-button equipment-folder-back" disabled={saving}
   onClick={() => onNavigate(listingUrl)}><ArrowLeft size={16}/>Danh sách thư mục lớp</button>}
  <section className="admin-card admin-list-card equipment-folders" aria-labelledby="equipment-folders-heading">
   <header className="admin-card-heading">
    <div><h2 id="equipment-folders-heading">{folderId ? folderName || 'Thư mục lớp' : 'Thư mục theo lớp'}</h2>
     {folder && <p>{[folder.classCode, !handover && `${quantity(folder.pending)} chờ tiếp nhận`,
      `${quantity(folder.accepted)} chờ bàn giao`, `${quantity(folder.delivered)} đã bàn giao`,
      handover && `${quantity(folder.documents)} biên bản đã cấp số`].filter(Boolean).join(' · ')}</p>}
    </div>
    <div className="equipment-folder-header-actions">
    {!handover && folderId !== unassigned && (folder?.accepted > 0 || folder?.delivered > 0) && <button type="button" className="admin-secondary"
     onClick={() => onNavigate(handoverPath(folderId, {stage: 'ALL'}))} disabled={saving}>
     <FileText size={16} aria-hidden="true"/>Mở bàn giao của lớp
    </button>}
    {canSelect && folder?.pending > 0 &&
     <button type="button" onClick={showConfirmation} disabled={busy || Boolean(failure) || !chosen.length || selectionShortage.length > 0}>
      <Check size={16} aria-hidden="true"/>Tiếp nhận yêu cầu{chosen.length ? ` (${quantity(chosen.length)})` : ''}
     </button>}
    {learnerView && canHandover && <button type="button" onClick={exportDocuments}
     disabled={busy || exporting || Boolean(failure) || !data?.total}>
     <Download size={16} aria-hidden="true"/>{exporting ? 'Đang tạo biên bản…' : 'Tạo biên bản hàng loạt'}
    </button>}
    </div>
   </header>
   {handover && exportError && <div className="equipment-folder-stock"><AdminMessage error={exportError}/></div>}
   {!handover && folder?.pending > 0 && !loading && !failure && <div className="equipment-folder-stock">
    {folderId === unassigned ? <p>Yêu cầu cũ chưa gắn lớp. Mở từng yêu cầu để kiểm tra.</p> : <>
     {inventory?.missingTypeCount > 0 && <p className="field-error">{quantity(inventory.missingTypeCount)} yêu cầu chưa có loại thiết bị.</p>}
     {inventory?.missingStudentCount > 0 && <p className="field-error">{quantity(inventory.missingStudentCount)} yêu cầu chưa gắn học viên.</p>}
     {canSelect && <p>{chosen.length ? `Đã chọn ${quantity(chosen.length)} yêu cầu để tiếp nhận.` : 'Tích chọn các yêu cầu cần tiếp nhận rồi bấm “Tiếp nhận yêu cầu”.'}</p>}
     {selectionShortage.length > 0 ? <ul className="field-error">
      {selectionShortage.map(item => <li key={item.id}>{item.name} · Các yêu cầu đã chọn cần {quantity(item.required)}, kho còn {quantity(item.available)}</li>)}
     </ul> : inventory?.shortages?.length > 0 && <ul className="equipment-folder-stock-note">
      {inventory.shortages.map((item, index) => <li key={item.id || index}>{item.name} · Cả lớp cần {quantity(item.required)}, kho còn {quantity(item.available)}. Hãy chọn số yêu cầu vừa với tồn kho.</li>)}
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
    {learnerView ? <select aria-label="Trạng thái bàn giao" value={stage} disabled={saving}
     onChange={event => onNavigate(handoverPath(folderId, {stage: event.target.value, search: query}))}>
     {Object.entries(handoverStages).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
    </select> : Boolean(folderId) && <select aria-label="Lọc trạng thái" value={status} disabled={saving}
     onChange={event => {setStatus(event.target.value);setPage(0);}}>
     <option value="">Tất cả trạng thái</option>
     {Object.entries(equipmentRequestStatuses).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
    </select>}
    <button type="submit" className="admin-secondary" disabled={saving}>Tìm kiếm</button>
   </form>
   {loading || failure ? <AdminLoading error={failure} onRetry={reload}/>
    : !data?.items?.length ? <div className="admin-empty">{learnerView ? 'Không có học viên phù hợp.' : folderId ? 'Không có yêu cầu phù hợp.' : 'Chưa có thư mục lớp phù hợp.'}</div>
    : learnerView ? <LearnerHandoverList learners={data.items} focusId={focusId}
     canOpenRequest={canOpenRequest} canViewReceipt={canViewReceipt} onOpen={openRequest}/>
    : folderId ? <div className="admin-table-scroll"><table className="admin-table equipment-learner-requests">
     <thead><tr>{canSelect && <th scope="col" className="equipment-select-cell">
      <SelectAllRequests rows={selectableRows} selected={selected} disabled={saving}
       onChange={checked => setSelected(checked ? new Map(selectableRows.map(row => [row.id, row])) : new Map())}/>
     </th>}{['Học viên','Yêu cầu','Loại thiết bị','Số lượng','Ngày tạo','Trạng thái','Thao tác'].map(label => <th key={label} scope="col">{label}</th>)}</tr></thead>
     <tbody>{data.items.map(request => <tr key={request.id} className={selected.has(request.id) ? 'is-selected' : undefined}>
      {canSelect && <td className="equipment-select-cell">{selectableRequest(request) &&
       <input type="checkbox" aria-label={'Chọn yêu cầu của ' + (request.studentName || request.title)} disabled={saving}
        checked={selected.has(request.id)} onChange={event => toggle(request, event.target.checked)}/>}</td>}
      <td><strong>{request.studentName || 'Chưa gắn học viên'}</strong>{request.studentCode && <small>{request.studentCode}</small>}</td>
      <td>{request.title}</td><td>{request.groupName || 'Chưa chọn'}</td><td>{quantity(request.quantity)}</td>
      <td>{formatTime(request.createdAt)}</td>
      <td><EquipmentRequestBadge request={request}/></td>
      <td><div className="equipment-folder-actions">
       {canOpenRequest && <button type="button" className="admin-text-button" onClick={() => openRequest('EquipmentRequestDetail_IT', request.id)}><ArrowUpRight size={14} aria-hidden="true"/>Xem chi tiết</button>}
      </div></td>
     </tr>)}</tbody>
    </table></div>
    : <ul className="equipment-folder-list">{data.items.map(item => <li key={item.id}>
     <i className="equipment-folder-icon"><Folder size={22} aria-hidden="true"/></i>
     <div className="equipment-folder-name"><strong>{item.id === unassigned ? 'Chưa gắn lớp' : item.className || item.classCode}</strong>
      {item.classCode && <small>{item.classCode}</small>}</div>
     <dl className={'equipment-folder-counts' + (handover ? ' is-handover' : '')}>
      <div><dt>Yêu cầu</dt><dd>{quantity(item.total)}</dd></div>
      {!handover && <div><dt>Chờ tiếp nhận</dt><dd>{quantity(item.pending)}</dd></div>}
      <div><dt>Chờ bàn giao</dt><dd>{quantity(item.accepted)}</dd></div>
      <div><dt>Đã bàn giao</dt><dd>{quantity(item.delivered)}</dd></div>
     </dl>
     <button type="button" className="admin-secondary" onClick={() => onNavigate(handover ? handoverPath(item.id, {stage: 'ALL'}) : equipmentRequestFolderPath(item.id))}
      aria-label={`Mở thư mục ${item.classCode || item.className || 'chưa gắn lớp'}`}><FolderOpen size={16}/>Mở thư mục</button>
    </li>)}</ul>}
   {!loading && !failure && data && (data.totalPages > 1 || data.page > 0) &&
    <AdminPagination page={data.page} total={data.total} totalPages={data.totalPages} size={data.size || 25} onPage={changePage}/>}
  </section>
  {pending !== null && <AdminDialog title="Tiếp nhận yêu cầu đã chọn" busy={saving} onClose={() => setPending(null)}>
   <form className="admin-dialog-body" onSubmit={acceptSelected}>
    <AdminMessage error={actionError}/>
    <p>Tiếp nhận <strong>{quantity(pending.length)} yêu cầu</strong> đã chọn của {folder?.classCode || folderName}.</p>
    <ul className="equipment-accept-list">{pending.map(request => <li key={request.id}>
     <strong>{request.studentName}</strong><small>{request.studentCode} · {request.title} · {request.groupName}</small>
    </li>)}</ul>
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
