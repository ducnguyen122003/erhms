import {ArrowUpRight, CalendarCheck, GraduationCap, UserCheck, Users} from 'lucide-react';
import {classLearnerPath} from './access';
import {display} from './definitions';
import {StatRow} from './face/FaceParts';
import {lowAttendance, passes, rosterSummary} from './classRosterSummary.js';
import './class-learner.css';

const number = new Intl.NumberFormat('vi-VN', {maximumFractionDigits: 2});
const score = value => value == null ? '—' : number.format(value);

function Attendance({student}) {
 if (!student.finalizedSessions) return <span>Chưa có buổi chốt</span>;
 const rate = student.attendanceRate == null ? null : Number(student.attendanceRate);
 const details = [
  student.lateSessions ? 'Muộn ' + student.lateSessions : '',
  student.absentSessions ? 'Vắng ' + student.absentSessions : '',
  student.excusedSessions ? 'Có phép ' + student.excusedSessions : ''
 ].filter(Boolean).join(' · ');
 return <>
  <span className={'admin-badge' + (lowAttendance(student) ? ' is-danger' : '')}>
   {student.attendedSessions}/{student.finalizedSessions} buổi · {number.format(rate ?? 0)}%
  </span>
  {details && <small>{details}</small>}
 </>;
}

function Total({student}) {
 if (student.totalScore == null) return <span>—</span>;
 return <>
  <strong>{score(student.totalScore)}</strong>
  <small><span className={'admin-badge' + (passes(student) ? '' : ' is-warning')}>{passes(student) ? 'Đạt' : 'Chưa đạt'}</span></small>
 </>;
}

/** Plain roster of the class management page; attendance and scores live on the class tracking page. */
function PlainRoster({students}) {
 return <div className="admin-table-scroll">
  <table className="admin-table">
   <thead><tr><th scope="col">Mã học viên</th><th scope="col">Họ và tên</th><th scope="col">Trạng thái học</th></tr></thead>
   <tbody>{students.map(student => <tr key={student.enrollmentId || student.studentId}>
    <td>{student.studentCode || '—'}</td>
    <td><strong>{student.studentName}</strong></td>
    <td>{display(student.status)}</td>
   </tr>)}</tbody>
  </table>
 </div>;
}

export default function ClassRoster({students = [], classId, progress = false, canOpen = false, onNavigate}) {
 const summary = rosterSummary(students);
 return <section className={'screen-related' + (progress ? ' class-roster' : '')} aria-labelledby="class-roster-heading">
  <h3 id="class-roster-heading">Danh sách học viên</h3>
  {!students.length ? <p className="admin-muted">Chưa có học viên trong danh sách của lớp.</p>
   : !progress ? <PlainRoster students={students}/> : <>
   <StatRow items={[
    {label: 'Học viên trong lớp', value: summary.count.toLocaleString('vi-VN'), icon: Users},
    {label: 'Buổi đã chốt điểm danh', value: summary.held + '/' + summary.planned, icon: CalendarCheck},
    {label: 'Tỷ lệ có mặt trung bình', value: summary.rate == null ? '—' : number.format(summary.rate) + '%', icon: UserCheck},
    {label: 'Điểm tổng kết trung bình', value: summary.total == null ? '—' : number.format(summary.total), icon: GraduationCap}
   ]}/>
   <p className="admin-muted">
    Điểm danh tính trên các buổi đã chốt; điểm chỉ hiện khi giảng viên đã công bố.
    {summary.total != null && ' Đã có điểm tổng kết ' + summary.graded + '/' + summary.count + ' học viên.'}
   </p>
   <div className="admin-table-scroll">
    <table className="admin-table">
     <thead><tr>
      <th scope="col">Học viên</th><th scope="col">Điểm danh</th>
      <th scope="col"><abbr title="Điểm kiểm tra lần 1">KT 1</abbr></th>
      <th scope="col"><abbr title="Điểm kiểm tra lần 2">KT 2</abbr></th>
      <th scope="col">Cuối kỳ</th><th scope="col">Tổng kết</th>{canOpen && <th scope="col"><span className="admin-sr-only">Thao tác</span></th>}
     </tr></thead>
     <tbody>{students.map(student => <tr key={student.enrollmentId || student.studentId}>
      <td><strong>{student.studentName}</strong><small>{student.studentCode || '—'} · {display(student.status)}</small></td>
      <td><Attendance student={student}/></td>
      <td>{score(student.firstTestScore)}</td>
      <td>{score(student.secondTestScore)}</td>
      <td>{score(student.finalTestScore)}</td>
      <td><Total student={student}/></td>
      {canOpen && <td>
       <button type="button" className="admin-text-button" aria-label={'Xem chi tiết học viên ' + student.studentName}
        onClick={() => onNavigate(classLearnerPath(classId, student.studentId))}>Chi tiết<ArrowUpRight size={13}/></button>
      </td>}
     </tr>)}</tbody>
    </table>
   </div>
  </>}
 </section>;
}
