import {useEffect, useRef, useState} from 'react';
import {ArrowLeft, CheckCircle2, Clock3, KeyRound, Pause, ScanFace, TriangleAlert, UserRoundX} from 'lucide-react';
import {api} from '../../api';
import {AdminLoading, AdminPage} from '../../admin/AdminUI';
import {dashboardRoles} from '../../roles';
import {attendanceTime} from '../attendanceSchedule';
import {analyzeFaces, drawFaceFrames, loadFaceEngine} from '../face/faceEngine';
import {playBeep, playError, unlockSound} from '../face/feedback';
import {useCamera} from '../face/useCamera';
import {CameraPicker, CameraView, EngineNotice} from '../face/FaceParts';
import {CHECK_IN_CODE_LENGTH, attendanceLabels, clock, descriptorDistance, faceQuality, largestFace, normalizeCheckInCode, selfCheckInFeedback} from '../face/faceMath';
import {averageDescriptor, frontalEnough, headPose, prominentFaces} from '../face/facePose';
import '../face/face.css';

const attended = attendance => ['PRESENT', 'LATE'].includes(attendance?.status);

function SessionChip({session}) {
 if (attended(session)) {
  return <span className={'face-chip ' + (session.status === 'LATE' ? 'is-late' : 'is-present')}>
   {session.status === 'LATE' ? <Clock3 size={13}/> : <CheckCircle2 size={13}/>}{attendanceLabels[session.status]} {clock(session.checkedInAt)}</span>;
 }
 if (session.status) return <span className="face-chip is-absent">{attendanceLabels[session.status]}</span>;
 if (session.attendanceFinalized) return <span className="face-chip">Đã chốt</span>;
 return <span className={'face-chip' + (session.window === 'OPEN' ? ' is-info' : '')}>
  {session.window === 'OPEN' ? 'Đang mở điểm danh' : session.window === 'NOT_YET' ? 'Chưa đến giờ' : 'Đã kết thúc'}</span>;
}

function Result({result}) {
 if (!result) return null;
 const Icon = result.tone === 'success' || result.tone === 'info' ? CheckCircle2 : result.tone === 'error' ? UserRoundX : TriangleAlert;
 return <div key={result.key} className={`face-result is-${result.tone} is-fresh`} role="status" aria-live="polite">
  <span className="face-avatar"><Icon size={30}/></span>
  <div><strong>{result.title}</strong><p>{result.detail}</p></div>
  {result.similarity !== undefined && <small>Độ tương đồng {result.similarity}%</small>}
 </div>;
}

export default function StudentCheckIn({user, onLogout}) {
 const videoRef = useRef(null), canvasRef = useRef(null), inputRef = useRef(null);
 const camera = useCamera(videoRef);
 const [overview, setOverview] = useState(null), [loadError, setLoadError] = useState(''), [revision, setRevision] = useState(0);
 const [code, setCode] = useState(''), [verifying, setVerifying] = useState(false), [verified, setVerified] = useState(null);
 const [message, setMessage] = useState(null), [result, setResult] = useState(null);
 const [engine, setEngine] = useState({state: 'idle', error: ''});
 const [scanning, setScanning] = useState(false), [hint, setHint] = useState(''), [flash, setFlash] = useState('');
 const engineRef = useRef(null), runningRef = useRef(false), timerRef = useRef(0), tickRef = useRef(null);
 const previousRef = useRef(null), pauseRef = useRef(0), verifiedRef = useRef(null);
 verifiedRef.current = verified;

 useEffect(() => {
  const controller = new AbortController();
  setLoadError('');
  api('/api/workspace/self-check-in', {signal: controller.signal}).then(response => {
   if (!controller.signal.aborted) setOverview(response);
  }).catch(cause => {
   if (controller.signal.aborted) return;
   if (cause.status === 401) onLogout(); else setLoadError(cause.message);
  });
  return () => controller.abort();
 }, [revision, onLogout]);

 useEffect(() => {
  let alive = true;
  setEngine({state: 'loading', error: ''});
  loadFaceEngine().then(faceapi => {
   if (!alive) return;
   engineRef.current = faceapi;
   setEngine({state: 'ready', error: ''});
  }).catch(cause => {if (alive) setEngine({state: 'error', error: cause.message});});
  return () => {alive = false; runningRef.current = false; clearTimeout(timerRef.current);};
 }, []);

 const schedule = delay => {clearTimeout(timerRef.current); timerRef.current = setTimeout(() => tickRef.current?.(), delay);};

 function stopScan() {
  runningRef.current = false;
  clearTimeout(timerRef.current);
  setScanning(false);
  setHint('');
  drawFaceFrames(canvasRef.current, videoRef.current, []);
  camera.stop();
 }

 function restart() {
  stopScan();
  setVerified(null);
  setResult(null);
  setMessage(null);
  setCode('');
  setTimeout(() => inputRef.current?.focus(), 0);
 }

 async function submitCode(event) {
  event.preventDefault();
  unlockSound();
  const value = normalizeCheckInCode(code);
  if (value.length !== CHECK_IN_CODE_LENGTH) {
   setMessage({tone: 'error', text: `Mã điểm danh gồm ${CHECK_IN_CODE_LENGTH} ký tự chữ và số.`});
   return;
  }
  setVerifying(true);
  setMessage(null);
  setResult(null);
  try {
   const response = await api('/api/workspace/self-check-in/code', {method: 'POST', body: JSON.stringify({code: value})});
   if (response.outcome === 'OK') {
    setVerified({...response, code: value});
    if (attended(response.attendance)) setResult({...selfCheckInFeedback({outcome: 'ALREADY', attendance: response.attendance}), key: Date.now()});
   } else {
    playError();
    setMessage({tone: response.outcome === 'WRONG_CODE' ? 'error' : 'warning', text: response.message});
   }
  } catch (cause) {
   if (cause.status === 401) onLogout(); else {playError(); setMessage({tone: 'error', text: cause.message});}
  } finally {
   setVerifying(false);
  }
 }

 async function startScan() {
  unlockSound();
  setResult(null);
  setMessage(null);
  if (!engineRef.current) return;
  if (!camera.live && !(await camera.start(camera.deviceId))) return;
  previousRef.current = null;
  pauseRef.current = 0;
  runningRef.current = true;
  setScanning(true);
  setHint('Nhìn thẳng vào camera');
  schedule(300);
 }

 function show(response) {
  const feedback = selfCheckInFeedback(response);
  if (feedback.sound === 'beep') playBeep();
  else if (feedback.sound === 'error') playError();
  setFlash(feedback.tone);
  setTimeout(() => setFlash(''), 900);
  setResult({...feedback, similarity: response.similarity, key: Date.now()});
  if (response.attendance) setVerified(current => current && {...current, attendance: response.attendance});
  return feedback;
 }

 tickRef.current = async () => {
  if (!runningRef.current) return;
  const video = videoRef.current;
  if (!video || video.readyState < 2 || Date.now() < pauseRef.current) return schedule(200);
  const faces = await analyzeFaces(engineRef.current, video, {inputSize: 416, scoreThreshold: 0.5}).catch(() => []);
  if (!runningRef.current) return;
  const face = largestFace(faces);
  drawFaceFrames(canvasRef.current, video, faces.map(item => ({box: item.box, color: item === face ? '#ffffff' : 'rgba(255,255,255,.4)'})));
  const quality = faceQuality(face, video.videoWidth, {minScore: 0.6, minWidthRatio: 0.2});
  if (quality !== 'ok') {
   if (quality !== 'unclear') previousRef.current = null;
   setHint(quality === 'none' ? 'Đưa khuôn mặt vào khung hình' : quality === 'far' ? 'Đưa camera lại gần khuôn mặt hơn' : 'Giữ yên và nhìn thẳng vào camera');
   return schedule(150);
  }
  if (prominentFaces(faces, face) > 1) {
   previousRef.current = null;
   setHint('Chỉ một người trong khung hình');
   return schedule(150);
  }
  if (!frontalEnough(headPose(face.landmarks))) {
   previousRef.current = null;
   setHint('Nhìn thẳng vào camera');
   return schedule(120);
  }
  const previous = previousRef.current;
  previousRef.current = face.descriptor;
  if (!previous || descriptorDistance(previous, face.descriptor) > 0.35) {
   setHint('Giữ yên khuôn mặt…');
   return schedule(80);
  }
  previousRef.current = null;
  setHint('Đang xác minh khuôn mặt…');
  try {
   const response = await api('/api/workspace/self-check-in', {method: 'POST',
    body: JSON.stringify({code: verifiedRef.current.code, descriptor: averageDescriptor([previous, face.descriptor])})});
   const feedback = show(response);
   if (feedback.reset) {
    stopScan();
    setVerified(null);
    setCode('');
    setMessage({tone: 'error', text: response.message});
    return;
   }
   if (feedback.done || !feedback.retry) {
    stopScan();
    setRevision(value => value + 1);
    return;
   }
   pauseRef.current = Date.now() + 2500;
   setHint('Thử lại sau giây lát…');
   schedule(300);
  } catch (cause) {
   stopScan();
   if (cause.status === 401) onLogout(); else {playError(); setMessage({tone: 'error', text: cause.message});}
  }
 };

 const page = children => <AdminPage title="Điểm danh bằng mã" eyebrow={dashboardRoles[user.role]?.category} code="StudentCheckIn"
  description="Nhập mã điểm danh giảng viên đưa trong buổi học, rồi quét khuôn mặt để xác nhận bạn có mặt.">
  <div className="face-ui">{children}</div>
 </AdminPage>;
 if (!overview) return page(<AdminLoading error={loadError} onRetry={() => setRevision(value => value + 1)}/>);

 const session = verified?.session;
 const done = attended(verified?.attendance);
 return page(<>
  {!overview.hasFace && <div className="face-banner" role="alert"><TriangleAlert size={16}/>
   <span>Bạn chưa đăng ký khuôn mặt. Hãy liên hệ Tuyển sinh để đăng ký và sử dụng chức năng tự điểm danh.</span></div>}
  <div className="face-checkin">
   <section className="admin-card">
    {!verified ? <form className="face-code-form" onSubmit={submitCode}>
     <h2 className="face-step-title"><KeyRound size={18}/>Bước 1 · Nhập mã điểm danh</h2>
     <p className="face-muted">Mã gồm {CHECK_IN_CODE_LENGTH} ký tự, giảng viên hiển thị trong buổi học và đổi mỗi ngày.</p>
     <label className="admin-sr-only" htmlFor="check-in-code">Mã điểm danh</label>
     <input id="check-in-code" ref={inputRef} className="face-code-input" value={code} placeholder="VD: K7M2QX"
      onChange={event => setCode(normalizeCheckInCode(event.target.value))} autoComplete="off" autoCapitalize="characters"
      spellCheck={false} disabled={!overview.hasFace || verifying}/>
     {message && <div className={'face-banner' + (message.tone === 'error' ? ' is-error' : '')} role="alert"><TriangleAlert size={16}/><span>{message.text}</span></div>}
     <button type="submit" disabled={!overview.hasFace || verifying || code.length !== CHECK_IN_CODE_LENGTH}>
      <KeyRound size={15}/>{verifying ? 'Đang kiểm tra…' : 'Xác nhận mã'}</button>
    </form> : <div className="face-code-form is-wide">
     <h2 className="face-step-title"><ScanFace size={18}/>Bước 2 · Quét khuôn mặt</h2>
     <div className="face-session-meta">
      <strong>{session.title}</strong>
      <span>{session.classCode} · {session.className}{session.lecturerName ? ' · GV ' + session.lecturerName : ''}</span>
      <span>{attendanceTime(session.startsAt)} – {attendanceTime(session.endsAt)}{session.room ? ' · ' + session.room : ''} · sau {clock(verified.lateAfter)} tính đi muộn</span>
     </div>
     {!done && <>
      <CameraView videoRef={videoRef} canvasRef={canvasRef} camera={camera} scanning={scanning} flash={flash}
       hint={scanning ? hint : ''} badge={scanning ? 'Đang quét' : ''} onStart={engine.state === 'ready' ? startScan : undefined} startLabel="Bật camera & quét"/>
      <div className="face-controls">
       {scanning ? <button type="button" className="admin-secondary" onClick={stopScan}><Pause size={15}/>Dừng</button>
        : <button type="button" disabled={engine.state !== 'ready' || camera.state === 'starting'} onClick={startScan}>
         <ScanFace size={15}/>{engine.state === 'loading' ? 'Đang tải mô hình…' : 'Quét khuôn mặt'}</button>}
       <CameraPicker camera={camera} disabled={scanning}/>
      </div>
      <EngineNotice state={engine.state} error={engine.error}/>
     </>}
     <Result result={result}/>
     {message && <div className={'face-banner' + (message.tone === 'error' ? ' is-error' : '')} role="alert"><TriangleAlert size={16}/><span>{message.text}</span></div>}
     <button type="button" className="admin-secondary" onClick={restart}><ArrowLeft size={14}/>{done ? 'Điểm danh buổi khác' : 'Nhập mã khác'}</button>
    </div>}
   </section>
   <aside className="admin-card" aria-label="Buổi học hôm nay">
    <h2>Buổi học hôm nay</h2>
    {overview.sessions.length === 0 ? <p className="face-muted">Hôm nay bạn không có buổi học nào.</p>
     : <ul className="face-today">{overview.sessions.map(item => <li key={item.id}>
      <time dateTime={item.startsAt}>{attendanceTime(item.startsAt)} – {attendanceTime(item.endsAt)}</time>
      <div><b>{item.title}</b><small>{item.classCode} · {item.className}{item.lecturerName ? ' · ' + item.lecturerName : ''}</small></div>
      <SessionChip session={item}/>
     </li>)}</ul>}
    <p className="face-muted">Điểm danh mở từ 30 phút trước giờ học đến khi buổi học kết thúc. Mỗi lượt điểm danh kiểm tra đúng khuôn mặt của chính bạn.</p>
   </aside>
  </div>
 </>);
}
