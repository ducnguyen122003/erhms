import {useEffect, useRef, useState} from 'react';
import {ArrowLeft, ArrowUpRight, Camera, CheckCircle2, ImagePlus, Images, ScanFace, TriangleAlert, Upload, UserRoundX, Users, X} from 'lucide-react';
import {api} from '../../api';
import {AdminLoading, AdminMessage, AdminPage, AdminPagination, formatTime} from '../../admin/AdminUI';
import {dashboardRoles} from '../../roles';
import {screenPath} from '../access';
import {useUnsavedChanges} from '../ScreenForm';
import {analyzeFaces, analyzePhoto, cropFace, imageFileToCanvas, loadFaceEngine} from '../face/faceEngine';
import {playBeep, playCapture, unlockSound} from '../face/feedback';
import {useCamera} from '../face/useCamera';
import {CameraPicker, CameraView, EngineNotice, FaceAvatar, StatRow, photoUrl} from '../face/FaceParts';
import {faceQuality} from '../face/faceMath';
import '../face/face.css';

const uuidPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export default function FaceEnrollment(props) {
 return props.accountId ? <StudentFaces {...props} studentId={props.accountId}/> : <StudentList {...props}/>;
}

function Page({user, children}) {
 return <AdminPage title="Đăng ký khuôn mặt" eyebrow={dashboardRoles[user.role]?.category} code="FaceEnrollment"
  description="Đăng ký khuôn mặt từ ảnh chân dung hoặc camera để học viên sử dụng khi điểm danh.">
  <div className="face-ui">{children}</div>
 </AdminPage>;
}

function readFilters() {
 const params = new URLSearchParams(window.location.search);
 const page = params.get('page') || '';
 return {
  q: (params.get('q') || '').slice(0, 200),
  status: ['REGISTERED', 'MISSING'].includes(params.get('status')) ? params.get('status') : '',
  classId: uuidPattern.test(params.get('classId') || '') ? params.get('classId') : '',
  page: /^\d{1,6}$/.test(page) && Number(page) <= 100000 ? Number(page) : 0
 };
}

function toSearch(filters) {
 const params = new URLSearchParams();
 for (const [key, value] of Object.entries(filters)) if (value !== '' && value !== 0) params.set(key, String(value));
 return params.toString();
}

function StudentList({user, onNavigate, onLogout}) {
 const filters = readFilters(), query = toSearch(filters);
 const [search, setSearch] = useState(filters.q);
 const [data, setData] = useState(null), [loading, setLoading] = useState(true), [error, setError] = useState(''), [revision, setRevision] = useState(0);

 useEffect(() => {
  const controller = new AbortController();
  setLoading(true);
  setError('');
  api('/api/workspace/face/students' + (query ? '?' + query : ''), {signal: controller.signal}).then(result => {
   if (!controller.signal.aborted) setData(result);
  }).catch(cause => {
   if (controller.signal.aborted) return;
   if (cause.status === 401) onLogout(); else setError(cause.message);
  }).finally(() => {if (!controller.signal.aborted) setLoading(false);});
  return () => controller.abort();
 }, [query, revision, onLogout]);

 function update(changes) {
  const next = toSearch({...filters, page: 0, ...changes});
  onNavigate(screenPath('FaceEnrollment') + (next ? '?' + next : ''), {replace: true});
 }

 useEffect(() => {
  if (search.trim() === filters.q) return undefined;
  const timer = setTimeout(() => update({q: search.trim()}), 350);
  return () => clearTimeout(timer);
 }, [search]);

 const stats = data?.stats || [];
 return <Page user={user}>
  {stats.length === 4 && <StatRow items={[
   {label: stats[0].label, value: Number(stats[0].value).toLocaleString('vi-VN'), icon: Users},
   {label: stats[1].label, value: Number(stats[1].value).toLocaleString('vi-VN'), icon: ScanFace},
   {label: stats[2].label, value: Number(stats[2].value).toLocaleString('vi-VN'), icon: UserRoundX},
   {label: stats[3].label, value: Number(stats[3].value).toLocaleString('vi-VN'), icon: Images}
  ]}/>}
  <section className="admin-card">
   <div className="face-card-head"><h2>Danh sách học viên</h2></div>
   <div className="face-toolbar">
    <label>Tìm học viên<input type="search" maxLength={200} placeholder="Mã học viên, họ tên hoặc email…" value={search} onChange={event => setSearch(event.target.value)}/></label>
    <label>Lớp học<select value={filters.classId} onChange={event => update({classId: event.target.value})}>
     <option value="">Tất cả lớp</option>
     {(data?.classes || []).map(entry => <option key={entry.id} value={entry.id}>{entry.code} · {entry.name}</option>)}
    </select></label>
    <label>Trạng thái<select value={filters.status} onChange={event => update({status: event.target.value})}>
     <option value="">Tất cả</option><option value="REGISTERED">Đã đăng ký khuôn mặt</option><option value="MISSING">Chưa đăng ký</option>
    </select></label>
   </div>
   {loading || error ? <AdminLoading error={error} onRetry={() => setRevision(value => value + 1)}/>
    : !data.items.length ? <div className="admin-empty">Không có học viên phù hợp trong phạm vi của bạn.</div>
    : <div className="admin-table-scroll"><table className="admin-table">
     <thead><tr><th>Học viên</th><th>Email</th><th>Khuôn mặt</th><th>Ngày đăng ký</th><th>Thao tác</th></tr></thead>
     <tbody>{data.items.map(row => <tr key={row.id}>
      <td><div className="face-person"><FaceAvatar photoId={row.photoId} name={row.fullName}/><div><b>{row.fullName}</b><small>{row.studentCode}{!row.accountEnabled || row.accountLocked ? ' · Tài khoản đang khóa' : ''}</small></div></div></td>
      <td>{row.email}</td>
      <td>{Number(row.sampleCount) > 0 ? <span className="face-chip is-success"><CheckCircle2 size={13}/>Đã đăng ký</span>
       : <span className="face-chip is-warning"><TriangleAlert size={13}/>Chưa đăng ký</span>}</td>
      <td>{row.lastSampleAt ? formatTime(row.lastSampleAt) : '—'}</td>
      <td><button type="button" className="admin-text-button" onClick={() => onNavigate(screenPath('FaceEnrollment', row.id))}>
       {Number(row.sampleCount) > 0 ? 'Xem khuôn mặt' : 'Đăng ký khuôn mặt'}<ArrowUpRight size={13}/></button></td>
     </tr>)}</tbody>
    </table></div>}
   {data && !loading && !error && <AdminPagination page={data.page} total={data.total} size={data.size} totalPages={data.totalPages} onPage={page => update({page})}/>}
  </section>
 </Page>;
}

function CameraCapture({onCapture, busy}) {
 const videoRef = useRef(null);
 const camera = useCamera(videoRef);

 return <div className="face-capture">
  <div>
   <CameraView videoRef={videoRef} camera={camera} scanning={busy} badge={busy ? 'Đang phân tích' : ''}
    onStart={() => camera.start(camera.deviceId)}/>
   <div className="face-controls">
    <CameraPicker camera={camera} disabled={busy}/>
    {camera.live && <>
     <button type="button" disabled={busy} onClick={() => onCapture(videoRef.current)}><Camera size={15}/>Chụp khuôn mặt</button>
     <button type="button" className="admin-secondary" disabled={busy} onClick={camera.stop}>Tắt camera</button>
    </>}
   </div>
  </div>
  <p className="face-muted">Nhìn thẳng vào camera trong điều kiện đủ sáng. Giữ một người trong khung hình khi chụp.</p>
 </div>;
}

function StudentFaces({user, studentId, onNavigate, onLogout}) {
 const [data, setData] = useState(null), [loadError, setLoadError] = useState(''), [revision, setRevision] = useState(0);
 const [mode, setMode] = useState('upload'), [pending, setPending] = useState(null), [dragging, setDragging] = useState(false);
 const [processing, setProcessing] = useState(false), [saving, setSaving] = useState(false);
 const [error, setError] = useState(''), [notice, setNotice] = useState('');
 const [engine, setEngine] = useState({state: 'idle', error: ''});
 const engineRef = useRef(null), inFlight = useRef(false), dirty = useUnsavedChanges();

 useEffect(() => {
  const controller = new AbortController();
  setLoadError('');
  api('/api/workspace/face/students/' + studentId, {signal: controller.signal}).then(result => {
   if (controller.signal.aborted) return;
   setData(result);
   if (!result.canWrite) {
    setPending(null);
    dirty.current = false;
   }
  }).catch(cause => {
   if (controller.signal.aborted) return;
   if (cause.status === 401) onLogout(); else setLoadError(cause.message);
  });
  return () => controller.abort();
 }, [studentId, revision, onLogout]);

 const record = data?.record, samples = data?.samples || [], classes = data?.classes || [];
 const canEnroll = Boolean(data?.canWrite && !samples.length);
 const busy = processing || saving;

 async function ensureEngine() {
  if (engineRef.current) return engineRef.current;
  setEngine({state: 'loading', error: ''});
  try {
   engineRef.current = await loadFaceEngine();
   setEngine({state: 'ready', error: ''});
   return engineRef.current;
  } catch (cause) {
   setEngine({state: 'error', error: cause.message});
   throw cause;
  }
 }

 async function prepare(source, createInput) {
  if (!canEnroll || pending || inFlight.current) return;
  inFlight.current = true;
  setProcessing(true);
  setError('');
  setNotice('');
  try {
   const input = await createInput();
   const faceapi = await ensureEngine();
   const faces = source === 'CAMERA' ? await analyzeFaces(faceapi, input) : await analyzePhoto(faceapi, input);
   if (!faces.length) throw new Error('Không tìm thấy khuôn mặt. Hãy dùng ảnh rõ mặt hoặc chụp lại.');
   if (faces.length > 1) throw new Error('Ảnh có nhiều khuôn mặt. Hãy dùng ảnh chỉ có học viên cần đăng ký.');
   const [face] = faces;
   if (source === 'CAMERA') {
    const quality = faceQuality(face, input.width, {minScore: 0.7, minWidthRatio: 0.22});
    if (quality === 'far') throw new Error('Hãy đưa khuôn mặt lại gần camera hơn.');
    if (quality !== 'ok') throw new Error('Hãy giữ yên và nhìn thẳng vào camera trong điều kiện đủ sáng.');
    playCapture();
   }
   setPending({descriptor: face.descriptor, photo: cropFace(input, face.box), source, score: face.score});
   dirty.current = true;
  } catch (cause) {
   setError(cause.message);
  } finally {
   setProcessing(false);
   inFlight.current = false;
  }
 }

 function capture(video) {
  unlockSound();
  if (!video?.videoWidth || !video.videoHeight) return;
  prepare('CAMERA', () => {
   const frame = document.createElement('canvas');
   frame.width = video.videoWidth;
   frame.height = video.videoHeight;
   frame.getContext('2d').drawImage(video, 0, 0);
   return frame;
  });
 }

 function drop(event) {
  event.preventDefault();
  setDragging(false);
  if (busy || pending) return;
  if (event.dataTransfer.files.length !== 1) {
   setError('Chọn một ảnh chân dung để đăng ký.');
   return;
  }
  upload(event.dataTransfer.files[0]);
 }

 function upload(file) {
  if (!['image/jpeg', 'image/png'].includes(file.type)) {
   setError('Chọn ảnh JPG hoặc PNG để đăng ký.');
   return;
  }
  prepare('UPLOAD', () => imageFileToCanvas(file));
 }

 function discard() {
  setPending(null);
  setError('');
  dirty.current = false;
 }

 async function save() {
  if (!canEnroll || !pending || inFlight.current) return;
  unlockSound();
  inFlight.current = true;
  setSaving(true);
  setError('');
  setNotice('');
  try {
   const result = await api('/api/workspace/face/students/' + studentId + '/samples', {method: 'POST',
    body: JSON.stringify({samples: [pending]})});
   setData(result);
   setNotice(result.notice);
   discard();
   playBeep();
  } catch (cause) {
   if (cause.status === 401) onLogout();
   else {
    setError(cause.message);
    if (cause.status === 409) setRevision(value => value + 1);
   }
  } finally {
   setSaving(false);
   inFlight.current = false;
  }
 }

 if (!record) return <Page user={user}><AdminLoading error={loadError} onRetry={() => setRevision(value => value + 1)}/></Page>;

 return <Page user={user}>
  <section className="admin-card face-profile">
   <FaceAvatar large photoId={samples[0]?.id} name={record.fullName}/>
   <div>
    <h2>{record.fullName}</h2>
    <p>{record.studentCode} · {record.email}{record.phone ? ' · ' + record.phone : ''}</p>
    <div className="face-tally-chips">
     {samples.length ? <span className="face-chip is-success"><CheckCircle2 size={13}/>Đã đăng ký khuôn mặt</span>
      : <span className="face-chip is-warning"><TriangleAlert size={13}/>Chưa đăng ký khuôn mặt</span>}
     {(!record.accountEnabled || record.accountLocked) && <span className="face-chip is-danger">Tài khoản đang khóa</span>}
     {classes.map(entry => <span key={entry.id} className="face-chip">{entry.code}</span>)}
    </div>
   </div>
   <button type="button" className="admin-secondary" onClick={() => onNavigate(screenPath('FaceEnrollment'))}><ArrowLeft size={14}/>Danh sách học viên</button>
  </section>
  <AdminMessage error={loadError || error} notice={notice}/>

  {samples.length > 0 && <section className="admin-card">
   <div className="face-card-head"><div><h2>Khuôn mặt đã đăng ký</h2><p className="face-muted">Mỗi tài khoản học viên chỉ được đăng ký khuôn mặt một lần.</p></div></div>
   <div className="face-samples">{samples.map((sample, index) => <div className="face-sample" key={sample.id}>
    <img src={photoUrl(sample.id)} alt={'Ảnh khuôn mặt ' + (index + 1) + ' của ' + record.fullName} loading="lazy"/>
    <div><b>{sample.source === 'CAMERA' ? 'Chụp qua camera' : 'Ảnh tải lên'}</b><span>{formatTime(sample.createdAt)}</span>{sample.createdByName && <span>{sample.createdByName}</span>}</div>
   </div>)}</div>
  </section>}

  {canEnroll && <section className="admin-card" aria-busy={busy}>
   <div className="face-card-head">
    <div><h2>Đăng ký khuôn mặt</h2><p className="face-muted">Mỗi tài khoản chỉ được đăng ký khuôn mặt một lần. Kiểm tra ảnh và tên học viên trước khi lưu.</p></div>
    {!pending && <div className="face-tabs" role="group" aria-label="Cách đăng ký">
     <button type="button" disabled={busy} aria-pressed={mode === 'upload'} onClick={() => setMode('upload')}><Upload size={14}/>Tải ảnh lên</button>
     <button type="button" disabled={busy} aria-pressed={mode === 'camera'} onClick={() => setMode('camera')}><Camera size={14}/>Chụp qua camera</button>
    </div>}
   </div>
   <EngineNotice state={engine.state} error={engine.error}/>
   {pending ? <div className="face-registration-preview">
    <div className="face-sample">
     <img src={pending.photo} alt={'Ảnh chờ đăng ký của ' + record.fullName}/>
     <div><b>Ảnh chờ đăng ký</b><span>{pending.source === 'CAMERA' ? 'Chụp qua camera' : 'Ảnh tải lên'}</span></div>
    </div>
    <div className="face-actions">
     <button type="button" className="admin-secondary" disabled={busy} onClick={discard}><X size={15}/>Bỏ ảnh</button>
     <button type="button" disabled={busy} onClick={save}><ScanFace size={15}/>{saving ? 'Đang đăng ký…' : 'Xác nhận đăng ký'}</button>
    </div>
   </div> : mode === 'upload'
    ? <label className={'face-dropzone' + (dragging ? ' is-over' : '')}
      onDragOver={event => event.preventDefault()} onDragEnter={() => setDragging(true)} onDragLeave={() => setDragging(false)} onDrop={drop}>
      <ImagePlus size={28}/>
      <strong>{processing ? 'Đang phân tích ảnh…' : 'Chọn hoặc kéo thả một ảnh chân dung'}</strong>
      <span>Ảnh JPG hoặc PNG, tối đa 15 MB. Học viên cần nhìn thẳng và rõ mặt.</span>
      <input type="file" accept="image/jpeg,image/png" disabled={busy} onChange={event => {
       const [file] = event.target.files;
       if (file) upload(file);
       event.target.value = '';
      }}/>
     </label>
    : <CameraCapture busy={busy} onCapture={capture}/>}
  </section>}
 </Page>;
}
