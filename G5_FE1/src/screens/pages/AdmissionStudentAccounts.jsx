import {useEffect, useRef, useState} from 'react';
import {ArrowUpRight, RefreshCw, Search, UserPlus} from 'lucide-react';
import {api} from '../../api';
import {AdminDialog, AdminLoading, AdminMessage, AdminPage, AdminPagination} from '../../admin/AdminUI';
import {admissionPath, canScreen, screenPath} from '../access';
import '../student-accounts.css';

const endpoint = '/api/workspace/student-accounts/admissions';
const pageSize = 10;
const returnTo = 'admission-accounts';

export default function AdmissionStudentAccounts({user, functions, onNavigate, onLogout, onChanged, initialNotice}) {
 const [search, setSearch] = useState('');
 const [filter, setFilter] = useState({q: '', page: 0});
 const [data, setData] = useState(null);
 const [loading, setLoading] = useState(true);
 const [loadError, setLoadError] = useState('');
 const [revision, setRevision] = useState(0);
 const [notice, setNotice] = useState(initialNotice);
 const [selected, setSelected] = useState(null);
 const [creating, setCreating] = useState(false);
 const [createError, setCreateError] = useState(null);
 const request = useRef(null);
 const refresh = () => setRevision(value => value + 1);

 useEffect(() => () => request.current?.abort(), []);

 useEffect(() => {
  const timer = setTimeout(() => {
   const q = search.trim();
   setFilter(current => current.q === q ? current : {q, page: 0});
  }, 300);
  return () => clearTimeout(timer);
 }, [search]);

 useEffect(() => {
  const controller = new AbortController();
  setLoading(true);
  setLoadError('');
  const params = new URLSearchParams({...filter, size: pageSize});
  api(endpoint + '?' + params, {signal: controller.signal}).then(result => {
   if (controller.signal.aborted) return;
   const lastPage = Math.max(0, result.totalPages - 1);
   if (filter.page > lastPage) {
    setFilter(current => ({...current, page: lastPage}));
    return;
   }
   setData(result);
  }).catch(cause => {
   if (controller.signal.aborted) return;
   if (cause.status === 401) onLogout(); else setLoadError(cause.message);
  }).finally(() => {
   if (!controller.signal.aborted) setLoading(false);
  });
  return () => controller.abort();
 }, [filter, revision, onLogout]);

 function openCreate(row) {
  setSelected(row);
  setCreateError(null);
 }

 function closeCreate() {
  if (!request.current) setSelected(null);
 }

 async function createAccount(event) {
  event.preventDefault();
  if (request.current || !selected?.canCreate) return;
  const controller = new AbortController();
  request.current = controller;
  setCreating(true);
  setCreateError(null);
  setNotice('');

  try {
   const result = await api(endpoint + '/' + encodeURIComponent(selected.id), {
    method: 'POST',
    body: JSON.stringify({expectedEmail: selected.email, version: selected.version}),
    signal: controller.signal
   });
   if (controller.signal.aborted) return;
   setSelected(null);
   setNotice(result.notice);
   refresh();
   onChanged?.();
   if (result.accountId && canScreen('FaceEnrollment', user, functions)) {
    const query = new URLSearchParams({admissionId: selected.id, returnTo});
    onNavigate(screenPath('FaceEnrollment', result.accountId) + '?' + query, {notice: result.notice});
   }
  } catch (cause) {
   if (controller.signal.aborted) return;
   if (cause.status === 401) onLogout(); else setCreateError(cause);
  } finally {
   request.current = null;
   if (!controller.signal.aborted) setCreating(false);
  }
 }

 const rows = data?.items || [];
 const stale = createError?.status === 409 || createError?.status === 404;

 return <AdminPage title="Tạo tài khoản học viên" description="Cấp tài khoản cho học viên đã nộp đủ giấy tờ."
  code="AdmissionStudentAccounts" eyebrow="TUYỂN SINH & TƯ VẤN">
  <AdminMessage notice={notice}/>
  <section className="admin-card admin-list-card">
   <header className="admin-card-heading"><h2>Hồ sơ chờ tạo tài khoản</h2></header>
   <div className="student-account-toolbar">
    <label className="student-account-search"><Search size={16} aria-hidden="true"/>
     <input type="search" aria-label="Tìm hồ sơ" placeholder="Tìm theo họ tên, email, số điện thoại hoặc khóa học…"
      maxLength={200} value={search} onChange={event => setSearch(event.target.value)}/>
    </label>
    <button type="button" className="admin-secondary" disabled={loading || creating} onClick={refresh}><RefreshCw size={15}/>Tải lại</button>
   </div>
   {loading || loadError ? <AdminLoading error={loadError} onRetry={refresh}/> : <>
    {rows.length ? <div className="admin-table-scroll"><table className="admin-table">
     <thead><tr><th scope="col">Học viên</th><th scope="col">Thông tin liên hệ</th><th scope="col">Khóa học đăng ký</th><th scope="col">Thao tác</th></tr></thead>
     <tbody>{rows.map(row => <tr key={row.id}>
      <td><strong>{row.fullName}</strong></td>
      <td>
       {row.email || 'Chưa có email'}<small>{row.phone || 'Chưa có số điện thoại'}</small>
       {!row.canCreate && row.blockedReason && <small className="student-account-missing">{row.blockedReason}</small>}
      </td>
      <td>{row.enrollmentCourse || 'Chưa chọn khóa học'}</td>
      <td><div className="student-account-actions">
       {row.canCreate && <button type="button" className="admin-secondary" disabled={creating} onClick={() => openCreate(row)}
        aria-label={'Tạo tài khoản cho ' + row.fullName}><UserPlus size={15}/>Tạo tài khoản</button>}
       <button type="button" className="admin-text-button" disabled={creating}
        onClick={() => onNavigate(admissionPath('ListAdmissionApplicationDetail', 'intake', row.id, null, true))}>
        Xem hồ sơ<ArrowUpRight size={13}/>
       </button>
      </div></td>
     </tr>)}</tbody>
    </table></div> : <div className="admin-empty">
     <UserPlus size={24}/>
     <p>{filter.q ? 'Không tìm thấy hồ sơ phù hợp.' : 'Chưa có hồ sơ đủ giấy tờ đang chờ tạo tài khoản.'}</p>
     {filter.q && <button type="button" className="admin-secondary" onClick={() => setSearch('')}>Xóa tìm kiếm</button>}
    </div>}
    {data && <AdminPagination page={data.page} total={data.total} size={data.size} totalPages={data.totalPages}
     onPage={page => setFilter(current => ({...current, page}))}/>}
   </>}
  </section>
  {selected && <AdminDialog title="Tạo tài khoản học viên" busy={creating} onClose={closeCreate}>
   <form className="admin-dialog-body student-account-confirm" onSubmit={createAccount} aria-busy={creating}>
    <AdminMessage error={createError?.message}/>
    <p>Hệ thống sẽ gửi thông tin đăng nhập của <strong>{selected.fullName}</strong> đến <strong>{selected.email}</strong>.</p>
    <div className="admin-dialog-actions">
     <button type="button" className="admin-secondary" disabled={creating} onClick={closeCreate} data-initial-focus>Hủy</button>
     {stale ? <button type="button" onClick={() => {closeCreate(); refresh();}}><RefreshCw size={15}/>Tải lại danh sách</button>
      : <button type="submit" disabled={creating}><UserPlus size={15}/>{creating ? 'Đang tạo tài khoản…' : 'Xác nhận tạo tài khoản'}</button>}
    </div>
   </form>
  </AdminDialog>}
 </AdminPage>;
}
