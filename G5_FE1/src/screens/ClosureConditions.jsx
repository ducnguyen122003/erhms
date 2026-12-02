import {Check, Circle} from 'lucide-react';
import {display} from './definitions';

const number = new Intl.NumberFormat('vi-VN', {maximumFractionDigits: 4});

function Condition({label, description, complete}) {
 const StatusIcon = complete ? Check : Circle;

 return <p className={complete ? 'is-complete' : undefined}>
  <StatusIcon size={14} aria-hidden="true" />
  {label}
  <small>{description}</small>
 </p>;
}

function AcademicRequirements({details}) {
 const attendance = details.totalSessions > 0
  ? `${details.attendedSessions}/${details.totalSessions} buổi (${number.format(details.attendancePercent)}%)`
  : 'Chưa có buổi học';
 return <>
  <Condition
   label="Điểm cuối kỳ trên 4"
   description={details.finalScore == null ? 'Chưa công bố điểm cuối kỳ' : `${number.format(details.finalScore)}/10`}
   complete={details.finalPass}
  />
  <Condition
   label="Tổng điểm từ 5 trở lên"
   description={details.totalScore == null ? 'Chờ công bố đủ các đầu điểm' : `${number.format(details.totalScore)}/10`}
   complete={details.totalPass}
  />
  <p className="admin-muted">Chuyên cần (tham khảo) · {attendance}{details.absentSessions ? ` · vắng ${details.absentSessions} buổi` : ''}</p>
 </>;
}

function courseTimeText(completion) {
 const day = completion.endsOn ? display(completion.endsOn, 'endsOn') : '';
 if (completion.courseEnded) return day ? 'Đã kết thúc ngày ' + day : 'Đã kết thúc';
 if (!completion.lastLessonEndsAt) return 'Chưa có lịch buổi học cuối';
 return day ? 'Chưa kết thúc · ngày kết thúc dự kiến ' + day : 'Chưa kết thúc buổi học cuối';
}

function settlementText(completion) {
 if (completion.settled) return 'Đã đủ học phí và quyết toán bồi thường thiết bị';
 const missing = [];
 if (!completion.tuitionSettled) missing.push('còn học phí ' + display(completion.tuitionOutstanding, 'tuitionDue'));
 if (!completion.compensationSettled) missing.push(`còn ${completion.openIncidents} khoản bồi thường thiết bị chờ quyết toán`);
 return missing.join(' · ');
}

export default function ClosureConditions({record, conditions, completion, showAcademicDetails, canWrite, can, go, onClose, code, busy}) {
 const {academic, academicDetails, academicFailed, assets, finance, ready, withdrawal} = conditions;
 const completed = Boolean(conditions.completed ?? completion?.completed);
 const passed = academic || completion?.academicPassed;
 const academicStatus = passed ? 'Đã đạt yêu cầu về điểm'
  : completion?.gradesPublished ? 'Chưa đạt yêu cầu về điểm' : 'Chờ công bố đủ các đầu điểm';
 const isOverview = code === 'TrainingClosureDetail';
 const canCloseHere = code === 'TrainingClosureDetail_Ready' || code === 'TrainingClosureDetail_Withdrawal';
 const running = completion && !withdrawal && !academicFailed;

 return <section className="screen-conditions">
  {running && <>
   <h3>Điều kiện hoàn thành khóa học</h3>
   <Condition label="Thời gian khóa học đã kết thúc" description={courseTimeText(completion)} complete={completion.courseEnded} />
   {showAcademicDetails && academicDetails ? <AcademicRequirements details={academicDetails} />
    : <Condition label="Điểm học phần đạt" description={academicStatus} complete={passed} />}
   <Condition label="Đã trả thiết bị" description={completion.equipmentReturned ? 'Đã trả đủ thiết bị đã mượn' : `Còn ${completion.outstandingEquipment} thiết bị chưa trả`} complete={completion.equipmentReturned} />
   <Condition label="Đã tất toán học phí & bồi thường" description={settlementText(completion)} complete={completion.settled} />
   <p className={completed ? 'admin-message' : 'admin-muted'}>{completed
    ? `Đã công nhận hoàn thành khóa học${completion.completedAt ? ' · ' + display(completion.completedAt, 'completedAt') : ''}. Học viên có thể xem chứng chỉ trong mục Chứng chỉ.`
    : 'Hệ thống tự công nhận hoàn thành, cấp chứng chỉ và gửi email cho học viên khi đủ điều kiện.'}</p>
  </>}
  <h3>Điều kiện đóng hồ sơ</h3>
  {running
   ? <Condition label="Hoàn thành khóa học" description={completed ? 'Đã công nhận' : 'Chờ đủ điều kiện hoàn thành'} complete={completed} />
   : <Condition label={withdrawal ? 'Nghỉ giữa chừng' : 'Kết quả khóa học'}
    description={withdrawal ? 'Đã ghi nhận nghỉ học' : academicFailed ? 'Chưa đạt yêu cầu về điểm' : academicStatus} complete={withdrawal || academicFailed} />}
  <Condition label="Thu hồi thiết bị" description={assets ? 'Đã hoàn tất' : 'Chờ thu hồi'} complete={assets} />
  <Condition label="Quyết toán tài chính" description={finance ? 'Đã hoàn tất, gồm hoàn tiền cọc' : 'Chờ quyết toán, gồm hoàn tiền cọc'} complete={finance} />
  {canWrite && !record.closedAt && <>
   {ready && isOverview && can('TrainingClosureDetail_Ready') && <button type="button" disabled={busy} onClick={() => go('TrainingClosureDetail_Ready', record.id)}>Hồ sơ đủ điều kiện</button>}
   {canCloseHere && <button type="button" disabled={busy || !ready} onClick={onClose}>Đóng hồ sơ</button>}
   {can('RecordWithdrawal') && !withdrawal && !academic && !academicFailed && <button type="button" className="admin-text-button" disabled={busy} onClick={() => go('RecordWithdrawal', record.id)}>Ghi nhận nghỉ giữa chừng</button>}
  </>}
 </section>;
}
