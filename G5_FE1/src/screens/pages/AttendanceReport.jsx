import {useEffect, useState} from 'react';
import {ArrowLeft, ArrowUpRight, CheckCircle2, CircleX, Clock3, Download, GraduationCap, Info, Mail, Minus, Percent, TriangleAlert, Users} from 'lucide-react';
import {api} from '../../api';
import {AdminLoading, AdminMessage, AdminPage, AdminPagination} from '../../admin/AdminUI';
import {dashboardRoles} from '../../roles';
import {screenPath} from '../access';
import {statuses} from '../definitions';
import {attendanceTime} from '../attendanceSchedule';
import {StatRow} from '../face/FaceParts';
import {enrollmentResults} from '../face/faceMath';
import '../face/face.css';

const resultIcons = {success: CheckCircle2, danger: CircleX, warning: TriangleAlert};
const shortDate = value => new Date(value).toLocaleDateString('vi-VN', {timeZone: 'Asia/Ho_Chi_Minh', weekday: 'short', day: '2-digit', month: '2-digit', year: 'numeric'});
const day = value => value ? String(value).split('-').reverse().join('/') : '—';
const number = value => Number(value || 0).toLocaleString('vi-VN');

export default function AttendanceReport(props) {
 return props.accountId ? <ClassReport {...props} classId={props.accountId}/> : <ClassList {...props}/>;
}

function Page({user, children}) {
 return <AdminPage title="Thống kê chuyên cần" eyebrow={dashboardRoles[user.role]?.category} code="AttendanceReport"
  description="Tổng hợp dữ liệu điểm danh theo lớp. Học viên vắng nhiều được tự động gửi email nhắc đi học.">
  <div className="face-ui">{children}</div>
 </AdminPage>;
}

function ClassList({user, onNavigate, onLogout}) {
 const params = new URLSearchParams(window.location.search);
 const q = (params.get('q') || '').slice(0, 200), page = /^\d{1,6}$/.test(params.get('page') || '') ? Number(params.get('page')) : 0;
 const [search, setSearch] = useState(q);
 const [data, setData] = useState(null), [loading, setLoading] = useState(true), [error, setError] = useState(''), [revision, setRevision] = useState(0);
 const update = changes => {
  const next = new URLSearchParams();
  const values = {q, page: 0, ...changes};
  if (values.q) next.set('q', values.q);
  if (values.page) next.set('page', String(values.page));
  onNavigate(screenPath('AttendanceReport') + (next.toString() ? '?' + next : ''), {replace: true});
 };

 useEffect(() => {
  const controller = new AbortController();
  setLoading(true);
  setError('');
  api(`/api/workspace/attendance-report?q=${encodeURIComponent(q)}&page=${page}`, {signal: controller.signal}).then(result => {
   if (!controller.signal.aborted) setData(result);
  }).catch(cause => {
   if (controller.signal.aborted) return;
   if (cause.status === 401) onLogout(); else setError(cause.message);
  }).finally(() => {if (!controller.signal.aborted) setLoading(false);});
  return () => controller.abort();
 }, [q, page, revision, onLogout]);

 useEffect(() => {
  if (search.trim() === q) return undefined;
  const timer = setTimeout(() => update({q: search.trim()}), 350);
  return () => clearTimeout(timer);
 }, [search]);

 return <Page user={user}>
  <section className="admin-card">
   <div className="face-card-head"><div><h2>Lớp học</h2><p className="face-muted">Chọn lớp để xem thống kê từng học viên và từng buổi học.</p></div></div>
   <div className="face-toolbar" style={{gridTemplateColumns: 'minmax(0, 1fr)'}}>
    <label>Tìm lớp<input type="search" maxLength={200} placeholder="Mã lớp, tên lớp, khóa học hoặc giảng viên…" value={search} onChange={event => setSearch(event.target.value)}/></label>
   </div>
   {loading || error ? <AdminLoading error={error} onRetry={() => setRevision(value => value + 1)}/>
    : !data.items.length ? <div className="admin-empty">Không có lớp học trong phạm vi của bạn.</div>
    : <div className="admin-table-scroll"><table className="admin-table face-report-table">
     <thead><tr><th>Lớp học</th><th>Khóa học</th><th>Giảng viên</th><th>Thời gian</th><th className="face-num">Buổi đã học</th><th className="face-num">Đã chốt</th><th className="face-num">Học viên</th><th>Trạng thái</th><th>Thao tác</th></tr></thead>
     <tbody>{data.items.map(row => <tr key={row.id}>
      <td><div className="face-person" style={{minWidth: 0}}><div><b>{row.code}</b><small>{row.name}</small></div></div></td>
      <td>{row.courseName || '—'}</td>
      <td>{row.lecturerName || '—'}</td>
      <td>{day(row.startsOn)} – {day(row.endsOn)}</td>
      <td className="face-num">{number(row.heldSessions)}/{number(row.totalSessions)}</td>
      <td className="face-num">{number(row.finalizedSessions)}</td>
      <td className="face-num">{number(row.studentCount)}</td>
      <td><span className={'face-chip' + (row.status === 'ACTIVE' ? ' is-success' : row.status === 'COMPLETED' ? ' is-info' : '')}>{statuses[row.status] || row.status}</span></td>
      <td><button type="button" className="admin-text-button" onClick={() => onNavigate(screenPath('AttendanceReport', row.id))}>Xem thống kê<ArrowUpRight size={13}/></button></td>
     </tr>)}</tbody>
    </table></div>}
   {data && !loading && !error && <AdminPagination page={data.page} total={data.total} size={data.size} totalPages={data.totalPages} onPage={value => update({q, page: value})}/>}
  </section>
 </Page>;
}

function ResultBadge({result}) {
 const meta = enrollmentResults[result] || {label: result, tone: 'muted'};
 const Icon = resultIcons[meta.tone] || Minus;
 return <span className={'face-chip is-' + meta.tone}><Icon size={13} aria-hidden="true"/>{meta.label}</span>;
}

/** Thin meter: the fill shows the attendance rate; the badge beside it names the learner's status. */
function RateMeter({rate, result, attended, total}) {
 if (rate === null || rate === undefined) return <span className="face-muted">—</span>;
 const value = Number(rate), tone = enrollmentResults[result]?.tone;
 const label = `Tỷ lệ chuyên cần ${value.toLocaleString('vi-VN')}% (${attended}/${total} buổi)`;
 return <div className={'face-meter' + (tone ? ' is-' + tone : '')} role="img" aria-label={label} title={label}>
  <span className="face-meter-track"><span className="face-meter-fill" style={{width: Math.min(100, value) + '%'}}/></span>
  <b>{value.toLocaleString('vi-VN', {maximumFractionDigits: 1})}%</b>
 </div>;
}

function ClassReport({user, classId, onNavigate, onLogout}) {
 const [data, setData] = useState(null), [error, setError] = useState(''), [revision, setRevision] = useState(0);
 const [filter, setFilter] = useState('ALL'), [exporting, setExporting] = useState(false), [exportError, setExportError] = useState('');

 useEffect(() => {
  const controller = new AbortController();
  setError('');
  api(`/api/workspace/attendance-report/${classId}`, {signal: controller.signal}).then(result => {
   if (!controller.signal.aborted) setData(result);
  }).catch(cause => {
   if (controller.signal.aborted) return;
   if (cause.status === 401) onLogout(); else setError(cause.message);
  });
  return () => controller.abort();
 }, [classId, revision, onLogout]);

 async function exportExcel() {
  setExporting(true);
  setExportError('');
  try {
   const blob = await api(`/api/workspace/attendance-report/${classId}/export`, {responseType: 'blob'});
   const url = URL.createObjectURL(blob), link = document.createElement('a');
   link.href = url;
   link.download = `thong-ke-chuyen-can-${data.record.code}.xlsx`;
   document.body.appendChild(link);
   link.click();
   link.remove();
   setTimeout(() => URL.revokeObjectURL(url), 1000);
  } catch (cause) {
   if (cause.status === 401) onLogout(); else setExportError(cause.message);
  } finally {
   setExporting(false);
  }
 }

 if (!data) return <Page user={user}><AdminLoading error={error} onRetry={() => setRevision(value => value + 1)}/></Page>;

 const {record, summary, students, sessions} = data;
 const counts = students.reduce((all, row) => ({...all, [row.result]: (all[row.result] || 0) + 1}), {});
 const filters = [['ALL', 'Tất cả', students.length], ['FREQUENT_ABSENCE', 'Vắng nhiều', counts.FREQUENT_ABSENCE || 0],
  ['REGULAR', 'Đi học đều', counts.REGULAR || 0]];
 const shown = filter === 'ALL' ? students : students.filter(row => row.result === filter);
 const average = summary.averageRate === null ? '—' : Number(summary.averageRate).toLocaleString('vi-VN', {maximumFractionDigits: 1}) + '%';

 return <Page user={user}>
  <section className="admin-card face-profile">
   <span className="face-avatar is-large"><GraduationCap size={34}/></span>
   <div>
    <h2>{record.code} · {record.name}</h2>
    <p>{record.courseName || 'Chưa gắn khóa học'} · Giảng viên: {record.lecturerName || 'Chưa phân công'}</p>
    <p>{day(record.startsOn)} – {day(record.endsOn)} · {statuses[record.status] || record.status}</p>
   </div>
   <div className="face-actions">
    <button type="button" className="admin-secondary" onClick={() => onNavigate(screenPath('AttendanceReport'))}><ArrowLeft size={14}/>Danh sách lớp</button>
    <button type="button" disabled={exporting} onClick={exportExcel}><Download size={15}/>{exporting ? 'Đang xuất…' : 'Xuất Excel'}</button>
   </div>
  </section>
  <AdminMessage error={exportError}/>
  <StatRow items={[
   {label: 'Học viên đang theo học', value: number(summary.students), icon: Users},
   {label: `Vắng nhiều (từ ${summary.reminderLevel} buổi)`, value: number(summary.frequentAbsence), icon: TriangleAlert},
   {label: 'Email nhắc đi học đã gửi', value: number(summary.remindersSent), icon: Mail},
   {label: 'Tỷ lệ chuyên cần trung bình', value: average, icon: Percent}
  ]}/>
  {summary.complete
   ? <div className="face-banner is-success" role="status"><CheckCircle2 size={16}/><span>Đã chốt điểm danh đủ {summary.totalSessions} buổi — đây là kết quả chuyên cần cuối môn.</span></div>
   : <div className="face-banner" role="status"><Info size={16}/><span>Đã diễn ra {summary.heldSessions}/{summary.totalSessions} buổi, đã chốt điểm danh {summary.finalizedSessions} buổi. Số liệu tính cả các buổi chưa chốt; email nhắc chỉ gửi sau khi giảng viên chốt điểm danh buổi học.</span></div>}

  <section className="admin-card">
   <div className="face-card-head">
    <div><h2>Chuyên cần theo học viên</h2><p className="face-muted">{data.rule} Tỷ lệ = (có mặt + đi muộn) / tổng {summary.totalSessions} buổi.</p></div>
    <span className="face-chip is-info">Điểm danh khuôn mặt: {number(summary.faceCheckIns)}/{number(summary.attendedRecords)} lượt có mặt</span>
   </div>
   <div className="face-filters" role="group" aria-label="Lọc theo tình trạng">
    {filters.map(([value, label, total]) => <button key={value} type="button" className="admin-secondary" aria-pressed={filter === value} onClick={() => setFilter(value)}>{label} ({total})</button>)}
   </div>
   {!students.length ? <div className="admin-empty">Lớp chưa có học viên.</div> : <div className="admin-table-scroll"><table className="admin-table face-report-table">
    <thead><tr><th className="face-num">STT</th><th>Học viên</th><th className="face-num">Có mặt</th><th className="face-num">Đi muộn</th><th className="face-num">Vắng có phép</th><th className="face-num">Vắng</th><th className="face-num">Chưa ghi nhận</th><th>Tỷ lệ chuyên cần</th><th>Tình trạng</th><th className="face-num">Email nhắc</th><th className="face-num">Quét mặt</th></tr></thead>
    <tbody>{shown.map((row, index) => <tr key={row.studentId}>
     <td className="face-num">{index + 1}</td>
     <td><div className="face-person"><div><b>{row.studentName}</b><small>{row.studentCode}{Number(row.faceSamples) === 0 ? ' · chưa đăng ký khuôn mặt' : ''}</small></div></div></td>
     <td className="face-num">{number(row.present)}</td>
     <td className="face-num">{number(row.late)}</td>
     <td className="face-num">{number(row.excused)}</td>
     <td className="face-num">{number(row.absent)}</td>
     <td className="face-num">{number(row.pending)}</td>
     <td><RateMeter rate={row.attendanceRate} result={row.result} attended={row.attended} total={summary.totalSessions}/></td>
     <td><ResultBadge result={row.result}/></td>
     <td className="face-num" title={Number(row.reminders) > Number(row.remindersSent) ? 'Có email đang chờ gửi hoặc gửi lỗi' : undefined}>{number(row.remindersSent)}{Number(row.reminders) > Number(row.remindersSent) ? '*' : ''}</td>
     <td className="face-num">{number(row.faceCheckIns)}</td>
    </tr>)}</tbody>
   </table></div>}
   {students.length > 0 && !shown.length && <p className="face-muted" style={{marginTop: 12}}>Không có học viên ở nhóm này.</p>}
  </section>

  <section className="admin-card">
   <div className="face-card-head"><div><h2>Điểm danh theo buổi học</h2><p className="face-muted">“Chưa ghi nhận” là học viên chưa có trạng thái ở buổi đã diễn ra.</p></div></div>
   {!sessions.length ? <div className="admin-empty">Lớp chưa có lịch học.</div> : <div className="admin-table-scroll"><table className="admin-table face-report-table">
    <thead><tr><th>Ngày</th><th>Buổi học</th><th>Giờ</th><th>Phòng</th><th className="face-num">Có mặt</th><th className="face-num">Đi muộn</th><th className="face-num">Vắng có phép</th><th className="face-num">Vắng</th><th className="face-num">Chưa ghi nhận</th><th className="face-num">Quét mặt</th><th>Trạng thái</th></tr></thead>
    <tbody>{sessions.map(session => <tr key={session.id}>
     <td>{shortDate(session.startsAt)}</td>
     <td>{session.title}</td>
     <td>{attendanceTime(session.startsAt)} – {attendanceTime(session.endsAt)}</td>
     <td>{session.room || '—'}</td>
     <td className="face-num">{number(session.present)}</td>
     <td className="face-num">{number(session.late)}</td>
     <td className="face-num">{number(session.excused)}</td>
     <td className="face-num">{number(session.absent)}</td>
     <td className="face-num">{session.pending === null ? '—' : number(session.pending)}</td>
     <td className="face-num">{number(session.faceCheckIns)}</td>
     <td>{session.attendanceFinalized ? <span className="face-chip is-success"><CheckCircle2 size={13}/>Đã chốt</span>
      : session.held ? <span className="face-chip is-warning"><Clock3 size={13}/>Chưa chốt</span> : <span className="face-chip">Chưa diễn ra</span>}</td>
    </tr>)}</tbody>
   </table></div>}
  </section>
 </Page>;
}
