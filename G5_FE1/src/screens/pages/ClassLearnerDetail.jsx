import {useEffect, useState} from 'react';
import {ArrowLeft} from 'lucide-react';
import {api} from '../../api';
import {AdminLoading, AdminMessage, AdminPage, formatTime} from '../../admin/AdminUI';
import {dashboardRoles} from '../../roles';
import {screenPath} from '../access';
import {display} from '../definitions';
import {loanState} from '../classLearnerEquipment';
import {StudentProfileHeader, StudentProfileSections} from '../StudentProfile';
import '../class-learner.css';

const sections = [
 ['profile', 'Thông tin học viên'],
 ['grades', 'Điểm số'],
 ['attendance', 'Lịch điểm danh'],
 ['equipment', 'Thiết bị đang mượn']
];
const uuid = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const studentId = /^[1-9][0-9]*$/;
const number = new Intl.NumberFormat('vi-VN', {maximumFractionDigits: 4});

function point(value) {
 return value == null ? '—' : number.format(value);
}

function Grades({rows, totalScore}) {
 return <div className="class-learner-content">
  <h3>Bảng điểm đã công bố</h3>
  <p className="admin-muted">Điểm tổng kết {totalScore == null ? 'chưa có' : number.format(totalScore) + '/10'}</p>
  {rows.length ? <div className="admin-table-scroll"><table className="admin-table">
   <thead><tr><th scope="col">Đầu điểm</th><th scope="col">Trọng số</th><th scope="col">Điểm</th><th scope="col">Ngày công bố</th></tr></thead>
   <tbody>{rows.map(row => <tr key={row.id}>
    <td>{row.title}</td>
    <td>{row.weight == null ? '—' : number.format(row.weight) + '%'}</td>
    <td>{point(row.score)}</td>
    <td>{formatTime(row.publishedAt)}</td>
   </tr>)}</tbody>
  </table></div> : <p className="admin-muted">Chưa có điểm đã công bố cho lớp này.</p>}
 </div>;
}

function Attendance({rows, academicDetails}) {
 return <div className="class-learner-content">
  <h3>Lịch điểm danh</h3>
  {rows.length ? <>
   <p className="admin-muted">
    Đã ghi nhận có mặt hoặc đi muộn sau khi chốt {academicDetails.attendedSessions}/{academicDetails.totalSessions} buổi.
   </p>
   <div className="admin-table-scroll"><table className="admin-table">
    <thead><tr><th scope="col">Buổi học</th><th scope="col">Thời gian</th><th scope="col">Phòng</th><th scope="col">Điểm danh</th><th scope="col">Ghi chú</th></tr></thead>
    <tbody>{rows.map(row => <tr key={row.id}>
     <td>{row.title}</td>
     <td>{formatTime(row.startsAt)}</td>
     <td>{row.room || '—'}</td>
     <td>{row.status ? display(row.status) : 'Chưa ghi nhận'}<small>{row.attendanceFinalized ? 'Đã chốt' : 'Chưa chốt'}</small></td>
     <td className="class-learner-note">{row.note || '—'}</td>
    </tr>)}</tbody>
   </table></div>
  </> : <p className="admin-muted">Lớp chưa có buổi học trong lịch điểm danh.</p>}
 </div>;
}

function LoanRows({rows, returned}) {
 return <div className="admin-table-scroll"><table className="admin-table">
  <thead><tr><th scope="col">Thiết bị</th><th scope="col">Nhóm thiết bị</th><th scope="col">Ngày bàn giao</th>
   <th scope="col">{returned ? 'Ngày trả' : 'Hạn trả'}</th><th scope="col">Trạng thái</th></tr></thead>
  <tbody>{rows.map(row => {
   const state = loanState(row);
   return <tr key={row.id}>
    <td><strong>{row.assetCode}</strong><small>{row.assetName}</small></td>
    <td>{row.equipmentGroupName || '—'}</td>
    <td>{formatTime(row.receivedAt)}</td>
    <td>{formatTime(returned ? row.returnedAt : row.returnDueAt)}</td>
    <td><span className={'admin-badge ' + state.tone}>{state.label}</span></td>
   </tr>;
  })}</tbody>
 </table></div>;
}

function Equipment({rows}) {
 const borrowed = rows.filter(row => !row.returnedAt), returned = rows.filter(row => row.returnedAt);
 return <div className="class-learner-content">
  <h3>Thiết bị đang mượn</h3>
  <p className="admin-muted">{borrowed.length ? 'Học viên đang giữ ' + borrowed.length + ' thiết bị của lớp này.' : 'Học viên không còn giữ thiết bị nào của lớp này.'}</p>
  {borrowed.length > 0 && <LoanRows rows={borrowed}/>}
  {returned.length > 0 && <>
   <h3 className="class-learner-subheading">Đã trả lại</h3>
   <LoanRows rows={returned} returned/>
  </>}
 </div>;
}

export default function ClassLearnerDetail({user, accountId, onNavigate, onLogout}) {
 const classId = new URLSearchParams(window.location.search).get('classId');
 const valid = uuid.test(classId || '') && studentId.test(accountId || '');
 const endpoint = valid ? '/api/workspace/classes/' + classId + '/students/' + accountId : '';
 const [section, setSection] = useState('profile');
 const [request, setRequest] = useState(null);
 const [revision, setRevision] = useState(0);
 const data = request?.endpoint === endpoint ? request.data : null;
 const error = request?.endpoint === endpoint ? request.error : null;

 useEffect(() => {
  if (!endpoint) return;
  const controller = new AbortController();
  setRequest(null);
  api(endpoint, {signal: controller.signal}).then(result => {
   if (!controller.signal.aborted) setRequest({endpoint, data: result});
  }).catch(cause => {
   if (controller.signal.aborted) return;
   if (cause.status === 401) onLogout();
   else setRequest({endpoint, error: cause.message});
  });
  return () => controller.abort();
 }, [endpoint, revision, onLogout]);

 const back = () => onNavigate(uuid.test(classId || '') ? screenPath('ClassProgressDetail', classId) : screenPath('ListClassProgress'));

 return <AdminPage title="Chi tiết học viên trong lớp" description="Xem hồ sơ học viên, bảng điểm, lịch điểm danh và thiết bị đang mượn của lớp."
  eyebrow={dashboardRoles[user.role]?.category} code="ClassLearnerDetail">
  {!data ? <>
   {valid ? <AdminLoading error={error} onRetry={() => setRevision(value => value + 1)}/>
    : <AdminMessage error="Liên kết lớp và học viên không hợp lệ."/>}
   {(!valid || error) && <button type="button" className="admin-secondary" onClick={back}><ArrowLeft size={14}/>Quay lại</button>}
  </> : <>
   <StudentProfileHeader record={data.record} badge={<span className="admin-badge">{display(data.enrollment.status)}</span>}/>
   <section className="admin-card admin-list-card class-learner-card">
    <header className="admin-card-heading">
     <div>
      <h2>{data.classRecord.code} · {data.classRecord.name}</h2>
      <p>Giảng viên phụ trách <strong>{data.classRecord.lecturerName || 'Chưa phân công'}</strong></p>
     </div>
     <button type="button" className="admin-secondary" onClick={back}><ArrowLeft size={14}/>Quay lại lớp</button>
    </header>
    <div className="screen-actions class-learner-sections" role="group" aria-label="Thông tin học viên theo lớp">
     {sections.map(([key, label]) => <button key={key} type="button" aria-pressed={section === key}
      className={section === key ? undefined : 'admin-secondary'} onClick={() => setSection(key)}>{label}</button>)}
    </div>
    {section === 'profile' && <div className="class-learner-content"><StudentProfileSections record={data.record}/></div>}
    {section === 'grades' && <Grades rows={data.grades} totalScore={data.academicDetails.totalScore}/>}
    {section === 'attendance' && <Attendance rows={data.attendance} academicDetails={data.academicDetails}/>}
    {section === 'equipment' && <Equipment rows={data.equipment || []}/>}
   </section>
  </>}
 </AdminPage>;
}
