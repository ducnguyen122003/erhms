import {useEffect, useRef, useState} from 'react';
import {ArrowLeft, ArrowRight, CalendarDays, CheckCircle2, ChevronLeft, ChevronRight, Clock3, ListChecks, Maximize2, Minimize2, Pause, ScanFace, UserRoundX, Volume2, VolumeX} from 'lucide-react';
import {api} from '../../api';
import {AdminLoading, AdminMessage, AdminPage} from '../../admin/AdminUI';
import {dashboardRoles} from '../../roles';
import {canScreen, screenPath} from '../access';
import {attendanceDayLabel, attendanceDetailSearch, attendanceLocalDay, attendanceReturnSearch, attendanceTime, shiftAttendanceDay} from '../attendanceSchedule';
import {analyzeFaces, drawFaceFrames, loadFaceEngine} from '../face/faceEngine';
import {playBeep, playError, unlockSound} from '../face/feedback';
import {useCamera} from '../face/useCamera';
import {CameraPicker, CameraView, EngineNotice, FaceAvatar} from '../face/FaceParts';
import CheckInCodeCard from '../face/CheckInCodeCard';
import {attendanceLabels, checkInFeedback, clock, descriptorDistance, faceQuality, largestFace, lateAfterValue, lateOptions, recallRecent, recentDuration, rememberRecent} from '../face/faceMath';
import {averageDescriptor, frontalEnough, headPose, prominentFaces} from '../face/facePose';
import '../face/face.css';

/** Colour of the face box on the camera for a check-in outcome. */
const outcomeColor = outcome => ['CHECKED_IN', 'ALREADY'].includes(outcome) ? '#2bb673' : outcome === 'AMBIGUOUS' ? '#e2a23a' : '#d9534f';

const dayPattern = /^\d{4}-\d{2}-\d{2}$/;

export default function FaceAttendance(props) {
 return props.accountId ? <FaceCheckIn {...props} sessionId={props.accountId}/> : <SessionPicker {...props}/>;
}

function Page({user, children}) {
 return <AdminPage title="Điểm danh khuôn mặt" eyebrow={dashboardRoles[user.role]?.category} code="FaceAttendance"
  description="Học viên nhìn vào camera laptop để điểm danh. Khi nhận diện thành công hệ thống phát tiếng “bíp” và lưu ngay vào buổi học.">
  <div className="face-ui">{children}</div>
 </AdminPage>;
}

function SessionPicker({user, functions = [], onNavigate, onLogout}) {
 const requested = new URLSearchParams(window.location.search).get('date') || '';
 const day = dayPattern.test(requested) ? requested : '';
 const [data, setData] = useState(null), [error, setError] = useState(''), [revision, setRevision] = useState(0);
 useEffect(() => {
  const controller = new AbortController();
  setData(null);
  setError('');
  api('/api/workspace/face/sessions' + (day ? '?date=' + day : ''), {signal: controller.signal}).then(result => {
   if (!controller.signal.aborted) setData(result);
  }).catch(cause => {
   if (controller.signal.aborted) return;
   if (cause.status === 401) onLogout(); else setError(cause.message);
  });
  return () => controller.abort();
 }, [day, revision, onLogout]);

 const shown = data?.date || day || attendanceLocalDay();
 const choose = value => {if (dayPattern.test(value)) onNavigate(screenPath('FaceAttendance') + '?date=' + value, {replace: true});};
 const canReview = canScreen('ClassAttendance', user, functions);

 return <Page user={user}>
  <section className="admin-card">
   <div className="face-card-head">
    <div><h2>{attendanceDayLabel(shown)}{data && shown === data.today ? ' · Hôm nay' : ''}</h2><p className="face-muted">Chọn buổi học hôm nay của lớp bạn phụ trách để điểm danh.</p></div>
    <div className="face-actions">
     <button type="button" className="admin-secondary" aria-label="Ngày trước" onClick={() => choose(shiftAttendanceDay(shown, -1))}><ChevronLeft size={16}/></button>
     <label className="admin-sr-only" htmlFor="face-session-day">Ngày học</label>
     <input id="face-session-day" type="date" min="1000-01-01" max="9998-12-31" value={shown} onChange={event => choose(event.target.value)} style={{width: 160}}/>
     <button type="button" className="admin-secondary" aria-label="Ngày sau" onClick={() => choose(shiftAttendanceDay(shown, 1))}><ChevronRight size={16}/></button>
     <button type="button" className="admin-secondary" onClick={() => choose(attendanceLocalDay())}><CalendarDays size={15}/>Hôm nay</button>
    </div>
   </div>
   {!data ? <AdminLoading error={error} onRetry={() => setRevision(value => value + 1)}/>
    : data.items.length === 0 ? <div className="admin-empty"><p>Không có buổi học nào của lớp bạn phụ trách trong ngày này.</p>
     {canScreen('ListAttendance', user, functions) && <button type="button" className="admin-secondary" onClick={() => onNavigate(screenPath('ListAttendance'))}><ListChecks size={15}/>Mở danh sách buổi điểm danh</button>}</div>
    : <ul className="face-sessions">{data.items.map(session => <li key={session.id}>
     <time dateTime={session.startsAt}>{attendanceTime(session.startsAt)} – {attendanceTime(session.endsAt)}</time>
     <div><strong>{session.title}</strong><span>{session.classCode} · {session.className}{session.room ? ' · ' + session.room : ''}</span></div>
     {session.attendanceFinalized ? <span className="face-chip is-success"><CheckCircle2 size={13}/>Đã chốt</span>
      : <span className="face-chip">{session.attendedCount}/{session.studentCount} đã điểm danh</span>}
     {shown === data.today && !session.attendanceFinalized
      ? <button type="button" onClick={() => onNavigate(screenPath('FaceAttendance', session.id))}><ScanFace size={15}/>Điểm danh</button>
      : <button type="button" className="admin-secondary" onClick={() => onNavigate(screenPath(canReview ? 'ClassAttendance' : 'FaceAttendance', session.id))}>Xem buổi</button>}
    </li>)}</ul>}
  </section>
 </Page>;
}

function StatusChip({row}) {
 const time = ['FACE', 'SELF'].includes(row.checkInMethod) && row.checkedInAt ? ' ' + clock(row.checkedInAt) : '';
 switch (row.status) {
  case 'PRESENT': return <span className="face-chip is-present"><CheckCircle2 size={13}/>Có mặt{time}</span>;
  case 'LATE': return <span className="face-chip is-late"><Clock3 size={13}/>Đi muộn{time}</span>;
  case 'EXCUSED': return <span className="face-chip is-excused">{attendanceLabels.EXCUSED}</span>;
  case 'ABSENT': return <span className="face-chip is-absent">{attendanceLabels.ABSENT}</span>;
  default: return <span className="face-chip">Chưa điểm danh</span>;
 }
}

function ResultCard({result}) {
 if (!result) return <div className="face-result">
  <span className="face-avatar"><ScanFace size={30}/></span>
  <div><strong>Sẵn sàng điểm danh</strong><p>Bấm “Bắt đầu quét”, học viên lần lượt nhìn thẳng vào camera. Thành công sẽ có tiếng “bíp”.</p></div>
 </div>;
 return <div key={result.key} className={`face-result is-${result.tone} is-fresh`} role="status" aria-live="polite">
  {result.student ? <FaceAvatar photoId={result.student.photoId} name={result.student.studentName}/> : <span className="face-avatar"><UserRoundX size={30}/></span>}
  <div><strong>{result.title}</strong><p>{result.student ? `${result.student.studentCode} · ` : ''}{result.detail}</p></div>
  {result.student && <small>Độ tương đồng {result.similarity}%</small>}
 </div>;
}

function FaceCheckIn({user, functions = [], sessionId, onNavigate, onLogout}) {
 const videoRef = useRef(null), canvasRef = useRef(null), kioskRef = useRef(null);
 const camera = useCamera(videoRef);
 const [data, setData] = useState(null), [loadError, setLoadError] = useState(''), [revision, setRevision] = useState(0);
 const [engine, setEngine] = useState({state: 'loading', error: ''});
 const [scanning, setScanning] = useState(false), [hint, setHint] = useState(''), [flash, setFlash] = useState('');
 const [result, setResult] = useState(null), [latest, setLatest] = useState(null), [notice, setNotice] = useState('');
 const [lateOption, setLateOption] = useState('15'), [sound, setSound] = useState(true), [fullscreen, setFullscreen] = useState(false);
 const engineRef = useRef(null), runningRef = useRef(false), timerRef = useRef(0), flashRef = useRef(0);
 const recentRef = useRef([]), previousRef = useRef(null), tickRef = useRef(null), settingsRef = useRef({});
 settingsRef.current = {lateOption, sound};

 useEffect(() => {
  const controller = new AbortController();
  setLoadError('');
  api(`/api/workspace/face/sessions/${sessionId}`, {signal: controller.signal}).then(response => {
   if (!controller.signal.aborted) setData(response);
  }).catch(cause => {
   if (controller.signal.aborted) return;
   if (cause.status === 401) onLogout(); else setLoadError(cause.message);
  });
  return () => controller.abort();
 }, [sessionId, revision, onLogout]);

 // Learners may also check in from their own devices with today's code: keep the roster current.
 useEffect(() => {
  const timer = setInterval(() => {
   if (document.hidden) return;
   api(`/api/workspace/face/sessions/${sessionId}`).then(response => setData(current => current
    ? {...current, students: response.students, counts: response.counts, canWrite: response.canWrite} : response)).catch(() => {});
  }, 5000);
  return () => clearInterval(timer);
 }, [sessionId]);

 useEffect(() => {
  let alive = true;
  loadFaceEngine().then(faceapi => {
   if (!alive) return;
   engineRef.current = faceapi;
   setEngine({state: 'ready', error: ''});
  }).catch(cause => {if (alive) setEngine({state: 'error', error: cause.message});});
  return () => {alive = false;};
 }, []);

 useEffect(() => {
  const update = () => setFullscreen(document.fullscreenElement === kioskRef.current);
  document.addEventListener('fullscreenchange', update);
  return () => {
   document.removeEventListener('fullscreenchange', update);
   runningRef.current = false;
   clearTimeout(timerRef.current);
   clearTimeout(flashRef.current);
  };
 }, []);

 const schedule = delay => {clearTimeout(timerRef.current); timerRef.current = setTimeout(() => tickRef.current?.(), delay);};

 function stop() {
  runningRef.current = false;
  clearTimeout(timerRef.current);
  setScanning(false);
  setHint('');
  previousRef.current = null;
  drawFaceFrames(canvasRef.current, videoRef.current, []);
 }

 async function start() {
  unlockSound();
  setNotice('');
  if (!camera.live && !(await camera.start(camera.deviceId))) return;
  runningRef.current = true;
  setScanning(true);
  setHint('Đưa khuôn mặt vào khung hình');
  schedule(150);
 }

 function show(response, descriptor, now) {
  const feedback = checkInFeedback(response);
  const recognised = response.outcome === 'CHECKED_IN' || response.outcome === 'ALREADY';
  const entry = {descriptor, outcome: response.outcome, until: now + recentDuration(response.outcome),
   hint: recognised ? `${response.student?.studentName || 'Học viên'} đã điểm danh` : feedback.title,
   label: recognised ? `${response.student?.studentName || 'Học viên'} · ${attendanceLabels[response.student?.status] || ''}` : feedback.title};
  recentRef.current = rememberRecent(recentRef.current, entry, now);
  if (settingsRef.current.sound) {
   if (feedback.sound === 'beep') playBeep();
   else if (feedback.sound === 'error') playError();
  }
  setResult({...feedback, student: recognised ? response.student : null, similarity: response.similarity, key: now});
  setFlash(feedback.tone);
  clearTimeout(flashRef.current);
  flashRef.current = setTimeout(() => setFlash(''), 900);
  if (Array.isArray(response.students)) setData(current => current && {...current, students: response.students, counts: response.counts});
  if (response.outcome === 'CHECKED_IN') setLatest(response.student?.studentId ?? null);
  setHint('');
  return entry;
 }

 tickRef.current = async () => {
  if (!runningRef.current) return;
  const video = videoRef.current, faceapi = engineRef.current;
  if (!faceapi) {setHint('Đang tải mô hình nhận diện…'); return schedule(400);}
  if (!video || video.readyState < 2 || document.hidden) return schedule(300);
  let faces;
  try {
   faces = await analyzeFaces(faceapi, video, {inputSize: 416, scoreThreshold: 0.5});
  } catch (cause) {
   setHint('Lỗi nhận diện: ' + cause.message);
   return schedule(1000);
  }
  if (!runningRef.current) return;
  const now = Date.now(), face = largestFace(faces);
  const recent = face ? recallRecent(recentRef.current, face.descriptor, now) : null;
  const color = recent ? outcomeColor(recent.outcome) : '#ffffff';
  drawFaceFrames(canvasRef.current, video, faces.map(item => ({box: item.box, color: item === face ? color : 'rgba(255,255,255,.45)',
   label: item === face && recent ? recent.label : ''})));
  const quality = faceQuality(face, video.videoWidth);
  if (quality !== 'ok') {
   if (quality !== 'unclear') previousRef.current = null;
   setHint(quality === 'none' ? 'Đưa khuôn mặt vào khung hình' : quality === 'far' ? 'Hãy lại gần camera hơn' : 'Giữ yên và nhìn thẳng vào camera');
   return schedule(150);
  }
  if (recent) {setHint(recent.hint); return schedule(250);}
  // Side views match less reliably than the frontal photo: ask the learner to face the camera.
  if (!frontalEnough(headPose(face.landmarks))) {
   previousRef.current = null;
   setHint('Nhìn thẳng vào camera');
   return schedule(120);
  }
  // Two consecutive, consistent frames: avoids blurred frames while someone is still moving, and their average
  // is steadier than either frame alone.
  const previous = previousRef.current;
  previousRef.current = face.descriptor;
  if (!previous || descriptorDistance(previous, face.descriptor) > 0.35) {
   setHint(prominentFaces(faces, face) > 1 ? 'Mỗi lần chỉ một người đứng trước camera' : 'Giữ yên khuôn mặt…');
   return schedule(80);
  }
  previousRef.current = null;
  const descriptor = averageDescriptor([previous, face.descriptor]);
  setHint('Đang nhận diện…');
  try {
   const response = await api(`/api/workspace/face/sessions/${sessionId}/check-in`, {method: 'POST',
    body: JSON.stringify({descriptor, lateAfterMinutes: lateAfterValue(settingsRef.current.lateOption)})});
   const entry = show(response, descriptor, now);
   // Mark the face with the result straight away instead of on the next scan.
   if (runningRef.current) drawFaceFrames(canvasRef.current, video, [{box: face.box, color: outcomeColor(entry.outcome), label: entry.label}]);
   if (runningRef.current) schedule(response.outcome === 'CHECKED_IN' ? 1200 : 500);
  } catch (cause) {
   if (cause.status === 401) {stop(); onLogout(); return;}
   if ([403, 404, 409].includes(cause.status)) {
    stop();
    setNotice(cause.message);
    setRevision(value => value + 1);
    return;
   }
   setHint('Mất kết nối máy chủ, đang thử lại…');
   if (runningRef.current) schedule(2000);
  }
 };

 async function toggleFullscreen() {
  try {
   if (document.fullscreenElement) await document.exitFullscreen();
   else await kioskRef.current?.requestFullscreen();
  } catch {/* Fullscreen can be refused by the browser; the kiosk still works. */}
 }

 const search = attendanceDetailSearch(new URLSearchParams(window.location.search)).toString();
 const review = () => onNavigate(screenPath('ClassAttendance', sessionId) + (search ? '?' + search : ''));
 if (!data) return <Page user={user}><AdminLoading error={loadError} onRetry={() => setRevision(value => value + 1)}/></Page>;

 const {session, counts, students} = data;
 const attended = counts.present + counts.late, total = counts.total;
 const lateAfter = lateAfterValue(lateOption);
 const lateFrom = lateAfter === null ? null : new Date(new Date(session.startsAt).getTime() + lateAfter * 60000);
 const ready = engine.state === 'ready';

 return <Page user={user}>
  <AdminMessage error={notice}/>
  {!data.canWrite && <div className="face-banner" role="status"><CalendarDays size={16}/>{data.attendanceRestriction || 'Buổi học chỉ xem được kết quả điểm danh.'}</div>}
  <div className="face-kiosk" ref={kioskRef}>
   <section className="admin-card" aria-label="Camera điểm danh">
    <CameraView videoRef={videoRef} canvasRef={canvasRef} camera={camera} scanning={scanning} flash={flash}
     hint={scanning ? hint : camera.live ? 'Đã tạm dừng quét' : ''} badge={scanning ? 'Đang quét' : ''}
     onStart={data.canWrite && ready ? start : undefined} startLabel="Bật camera & bắt đầu quét"/>
    <div className="face-controls">
     {scanning
      ? <button type="button" className="admin-secondary" onClick={stop}><Pause size={15}/>Tạm dừng</button>
      : <button type="button" disabled={!data.canWrite || !ready || camera.state === 'starting'} onClick={start}>
       <ScanFace size={16}/>{engine.state === 'loading' ? 'Đang tải mô hình…' : 'Bắt đầu quét'}</button>}
     <label>Đi muộn
      <select value={lateOption} onChange={event => setLateOption(event.target.value)}>
       {lateOptions.map(option => <option key={option.value} value={option.value}>{option.label}</option>)}
      </select>
     </label>
     <CameraPicker camera={camera} disabled={camera.state === 'starting'}/>
     <button type="button" className="admin-secondary" aria-pressed={sound} onClick={() => {unlockSound(); setSound(value => !value);}}>
      {sound ? <Volume2 size={15}/> : <VolumeX size={15}/>}{sound ? 'Âm báo bật' : 'Âm báo tắt'}</button>
     <button type="button" className="admin-secondary" onClick={toggleFullscreen}>{fullscreen ? <Minimize2 size={15}/> : <Maximize2 size={15}/>}{fullscreen ? 'Thu nhỏ' : 'Toàn màn hình'}</button>
    </div>
    <EngineNotice state={engine.state} error={engine.error}/>
    <ResultCard result={result}/>
   </section>
   <aside className="admin-card" aria-label="Học viên của buổi học">
    {data.canWrite && <CheckInCodeCard sessionId={sessionId} sessionTitle={`${session.title} · ${session.classCode}`} onLogout={onLogout}/>}
    <div className="face-session-meta">
     <strong>{session.title}</strong>
     <span>{session.classCode} · {session.className}</span>
     <span>{attendanceDayLabel(attendanceLocalDay(session.startsAt))} · {attendanceTime(session.startsAt)} – {attendanceTime(session.endsAt)}{session.room ? ' · ' + session.room : ''}</span>
     <span>{lateFrom ? `Quét sau ${clock(lateFrom)} được ghi nhận “Đi muộn”.` : 'Không tính đi muộn: mọi lượt quét ghi nhận “Có mặt”.'}</span>
    </div>
    <div className="face-tally">
     <div><strong>{attended}/{total}</strong><span>học viên đã điểm danh</span></div>
     <div className="face-progress" role="progressbar" aria-label="Tiến độ điểm danh" aria-valuemin={0} aria-valuemax={total} aria-valuenow={attended}>
      <span style={{width: total ? `${attended * 100 / total}%` : 0}}/>
     </div>
     <div className="face-tally-chips">
      <span className="face-chip is-present"><CheckCircle2 size={13}/>Có mặt {counts.present}</span>
      <span className="face-chip is-late"><Clock3 size={13}/>Đi muộn {counts.late}</span>
      <span className="face-chip">Chưa điểm danh {counts.pending}</span>
      {counts.registered < total && <span className="face-chip is-warning">Chưa đăng ký mặt {total - counts.registered}</span>}
     </div>
    </div>
    {counts.registered === 0 && total > 0 && <div className="face-banner"><UserRoundX size={16}/><span>Chưa học viên nào của lớp đăng ký khuôn mặt. Học viên có thể liên hệ Tuyển sinh để đăng ký.</span></div>}
    {students.length === 0 ? <p className="face-muted">Lớp chưa có học viên đang học.</p>
     : <ul className="face-roster">{students.map(row => <li key={row.studentId} className={row.studentId === latest ? 'is-latest' : ''}>
      <FaceAvatar photoId={row.photoId} name={row.studentName}/>
      <div><b>{row.studentName}</b><small>{row.studentCode}{row.checkInMethod === 'SELF' ? ' · Tự điểm danh bằng mã' : ''}{Number(row.faceSamples) === 0 ? ' · Chưa đăng ký khuôn mặt' : ''}</small></div>
      <StatusChip row={row}/>
     </li>)}</ul>}
    <div className="face-actions" style={{marginTop: 16}}>
     {canScreen('ClassAttendance', user, functions) && <button type="button" onClick={review}><ListChecks size={15}/>{data.canWrite ? 'Xem & chốt điểm danh' : 'Xem điểm danh'}<ArrowRight size={14}/></button>}
     {/* Face scanning is opened from the attendance list, so "another session" goes back there. */}
     <button type="button" className="admin-secondary" onClick={() => onNavigate(canScreen('ListAttendance', user, functions)
      ? screenPath('ListAttendance') + attendanceReturnSearch(new URLSearchParams(window.location.search))
      : screenPath('FaceAttendance') + '?date=' + attendanceLocalDay(session.startsAt))}><ArrowLeft size={14}/>Chọn buổi khác</button>
    </div>
   </aside>
  </div>
 </Page>;
}
