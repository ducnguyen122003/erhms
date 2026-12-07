import {useEffect, useRef, useState} from 'react';
import {ArrowLeft, ArrowUpRight, CheckCircle2, ImagePlus, Images, ScanFace, TriangleAlert, Upload, UserRoundX, Users, X} from 'lucide-react';
import {api} from '../../api';
import {AdminLoading, AdminMessage, AdminPage, AdminPagination, formatTime} from '../../admin/AdminUI';
import {dashboardRoles} from '../../roles';
import {admissionPath, canScreen, fromAdmissionAccounts, screenPath} from '../access';
import {admissionTab} from '../admissionDashboard';
import {useUnsavedChanges} from '../ScreenForm';
import {analyzePhoto, cropFace, imageFileToCanvas, loadFaceEngine} from '../face/faceEngine';
import {playBeep, unlockSound} from '../face/feedback';
import {EngineNotice, FaceAvatar, StatRow, photoUrl} from '../face/FaceParts';
import {headPose, poseLabel} from '../face/facePose';
import GuidedCapture from '../face/GuidedCapture';
import '../face/face.css';

const uuidPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export default function FaceEnrollment(props) {
 if (!props.accountId) return <StudentList {...props}/>;
 const params = new URLSearchParams(window.location.search);
 const admissionId = params.get('admissionId');
 const accountsOrigin = fromAdmissionAccounts(params) && canScreen('AdmissionStudentAccounts', props.user, props.functions);
 return <StudentFaces key={JSON.stringify([props.accountId, admissionId])} {...props}
  studentId={props.accountId} admissionId={admissionId} returnTab={admissionTab(params)} accountsOrigin={accountsOrigin}/>;
}

function Page({user, children}) {
 return <AdminPage title="Đăng ký khuôn mặt" eyebrow={dashboardRoles[user.role]?.category} code="FaceEnrollment"
  description="Đăng ký khuôn mặt kiểu Face ID: camera tự chụp 5 góc (thẳng, trái, phải, ngẩng, cúi) để học viên điểm danh chính xác.">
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

function StudentFaces({user, studentId, admissionId, returnTab, accountsOrigin, onNavigate, onLogout, initialNotice}) {
 const context = admissionId ? '?' + new URLSearchParams({admissionId}) : '';
 const admissionHref = uuidPattern.test(admissionId || '')
  ? admissionPath('ListAdmissionApplicationDetail', returnTab, admissionId)
  : null;
 const endpoint = '/api/workspace/face/students/' + encodeURIComponent(studentId);
 const backHref = accountsOrigin ? screenPath('AdmissionStudentAccounts') : admissionHref || screenPath('FaceEnrollment');
 const back = () => onNavigate(backHref);
 const backLabel = accountsOrigin ? 'Quay lại danh sách tạo tài khoản'
  : admissionHref ? 'Quay lại hồ sơ tuyển sinh' : 'Danh sách học viên';
 const [data, setData] = useState(null), [loadError, setLoadError] = useState(''), [revision, setRevision] = useState(0);
 const [mode, setMode] = useState('camera'), [pending, setPending] = useState(null), [dragging, setDragging] = useState(false);
 const [processing, setProcessing] = useState(false), [saving, setSaving] = useState(false);
 const [error, setError] = useState(''), [notice, setNotice] = useState(initialNotice || '');
 const [engine, setEngine] = useState({state: 'idle', error: ''});
 const engineRef = useRef(null), inFlight = useRef(false), dirty = useUnsavedChanges();

 useEffect(() => {
  const controller = new AbortController();
  setLoadError('');
  api(endpoint + context, {signal: controller.signal}).then(result => {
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
 }, [endpoint, context, revision, onLogout]);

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

 /** Analyses one uploaded portrait; the camera path captures its five angles in GuidedCapture. */
 async function prepare(file) {
  if (!canEnroll || pending || inFlight.current) return;
  inFlight.current = true;
  setProcessing(true);
  setError('');
  setNotice('');
  try {
   const input = await imageFileToCanvas(file);
   const faceapi = await ensureEngine();
   const faces = await analyzePhoto(faceapi, input);
   if (!faces.length) throw new Error('Không tìm thấy khuôn mặt. Hãy dùng ảnh rõ mặt, chụp chính diện.');
   if (faces.length > 1) throw new Error('Ảnh có nhiều khuôn mặt. Hãy dùng ảnh chỉ có học viên cần đăng ký.');
   const [face] = faces;
   if (face.box.width < Math.min(input.width, input.height) * 0.12) throw new Error('Khuôn mặt trong ảnh quá nhỏ. Hãy dùng ảnh chân dung cận mặt.');
   const pose = headPose(face.landmarks);
   if (pose && Math.abs(pose.yaw) > 0.25) throw new Error('Ảnh không chụp chính diện. Hãy dùng ảnh nhìn thẳng vào ống kính.');
   setPending({pose: 'FRONT', descriptor: face.descriptor, photo: cropFace(input, face.box), source: 'UPLOAD', score: face.score});
   dirty.current = true;
  } catch (cause) {
   setError(cause.message);
  } finally {
   setProcessing(false);
   inFlight.current = false;
  }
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
  prepare(file);
 }

 function discard() {
  setPending(null);
  setError('');
  dirty.current = false;
 }

 /** Saves one registration: the five camera angles, or a single uploaded portrait. Rethrows for the caller. */
 async function register(items) {
  if (!canEnroll || inFlight.current) return;
  unlockSound();
  inFlight.current = true;
  setSaving(true);
  setError('');
  setNotice('');
  try {
   const result = await api(endpoint + '/samples' + context, {method: 'POST', body: JSON.stringify({samples: items})});
   setData(result);
   setNotice(result.notice);
   discard();
   playBeep();
  } catch (cause) {
   if (cause.status === 401) onLogout();
   else if (cause.status === 409) setRevision(value => value + 1);
   throw cause;
  } finally {
   setSaving(false);
   inFlight.current = false;
  }
 }

 if (!record) return <Page user={user}>
  <AdminLoading error={loadError} onRetry={() => setRevision(value => value + 1)}/>
  {loadError && <button type="button" className="admin-secondary" onClick={back}><ArrowLeft size={14}/>{backLabel}</button>}
 </Page>;
 const frontal = samples.find(sample => sample.pose === 'FRONT') || samples[0];

 return <Page user={user}>
  <section className="admin-card face-profile">
   <FaceAvatar large photoId={frontal?.id} name={record.fullName}/>
   <div>
    <h2>{record.fullName}</h2>
    <p>{record.studentCode} · {record.email}{record.phone ? ' · ' + record.phone : ''}</p>
    <div className="face-tally-chips">
     {samples.length ? <span className="face-chip is-success"><CheckCircle2 size={13}/>Đã đăng ký khuôn mặt · {samples.length} ảnh</span>
      : <span className="face-chip is-warning"><TriangleAlert size={13}/>Chưa đăng ký khuôn mặt</span>}
     {(!record.accountEnabled || record.accountLocked) && <span className="face-chip is-danger">Tài khoản đang khóa</span>}
     {classes.map(entry => <span key={entry.id} className="face-chip">{entry.code}</span>)}
    </div>
    {data.plannedClass && <p className="face-muted face-planned-class" role="note">Lớp đã chọn khi hẹn nộp hồ sơ: <b>{data.plannedClass.code} · {data.plannedClass.name}</b>. Học viên sẽ được tự động xếp vào lớp này ngay sau khi lưu khuôn mặt.</p>}
   </div>
   <button type="button" className="admin-secondary" onClick={back}><ArrowLeft size={14}/>{backLabel}</button>
  </section>
  <AdminMessage error={loadError || error} notice={notice}/>

  {samples.length > 0 && <section className="admin-card">
   <div className="face-card-head"><div><h2>Khuôn mặt đã đăng ký</h2><p className="face-muted">Mỗi tài khoản học viên chỉ được đăng ký khuôn mặt một lần.</p></div></div>
   <div className="face-samples">{samples.map(sample => <div className="face-sample" key={sample.id}>
    <img src={photoUrl(sample.id)} alt={poseLabel(sample.pose) + ' · ' + record.fullName} loading="lazy"/>
    <span className="face-sample-pose">{poseLabel(sample.pose)}</span>
    <div><b>{sample.source === 'CAMERA' ? 'Chụp qua camera' : 'Ảnh tải lên'}</b><span>{formatTime(sample.createdAt)}</span>{sample.createdByName && <span>{sample.createdByName}</span>}</div>
   </div>)}</div>
  </section>}

  {canEnroll && <section className="admin-card" aria-busy={busy}>
   <div className="face-card-head">
    <div><h2>Đăng ký khuôn mặt</h2><p className="face-muted">Chụp đủ 5 góc giúp điểm danh nhận diện chính xác ở nhiều tư thế. Kiểm tra đúng học viên trước khi lưu.</p></div>
    {!pending && <div className="face-tabs" role="group" aria-label="Cách đăng ký">
     <button type="button" disabled={busy} aria-pressed={mode === 'camera'} onClick={() => setMode('camera')}><ScanFace size={14}/>Chụp 5 góc bằng camera</button>
     <button type="button" disabled={busy} aria-pressed={mode === 'upload'} onClick={() => setMode('upload')}><Upload size={14}/>Tải ảnh chân dung</button>
    </div>}
   </div>
   {mode === 'camera' ? <GuidedCapture studentName={record.fullName} saving={saving} onSave={register}/> : <>
    <EngineNotice state={engine.state} error={engine.error}/>
    {pending ? <div className="face-registration-preview">
     <div className="face-sample">
      <img src={pending.photo} alt={'Ảnh chờ đăng ký của ' + record.fullName}/>
      <div><b>Ảnh chờ đăng ký</b><span>Ảnh tải lên · nhìn thẳng</span></div>
     </div>
     <div className="face-actions">
      <button type="button" className="admin-secondary" disabled={busy} onClick={discard}><X size={15}/>Bỏ ảnh</button>
      <button type="button" disabled={busy} onClick={() => register([pending]).catch(cause => setError(cause.message))}><ScanFace size={15}/>{saving ? 'Đang đăng ký…' : 'Xác nhận đăng ký'}</button>
     </div>
    </div> : <label className={'face-dropzone' + (dragging ? ' is-over' : '')}
      onDragOver={event => event.preventDefault()} onDragEnter={() => setDragging(true)} onDragLeave={() => setDragging(false)} onDrop={drop}>
      <ImagePlus size={28}/>
      <strong>{processing ? 'Đang phân tích ảnh…' : 'Chọn hoặc kéo thả một ảnh chân dung'}</strong>
      <span>Ảnh JPG hoặc PNG, tối đa 15 MB, nhìn thẳng và rõ mặt. Chỉ có 1 góc nên kém chính xác hơn chụp 5 góc bằng camera.</span>
      <input type="file" accept="image/jpeg,image/png" disabled={busy} onChange={event => {
       const [file] = event.target.files;
       if (file) upload(file);
       event.target.value = '';
      }}/>
     </label>}
   </>}
  </section>}
 </Page>;
}
