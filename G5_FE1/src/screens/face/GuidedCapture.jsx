import {useEffect, useRef, useState} from 'react';
import {ArrowDown, ArrowLeft, ArrowRight, ArrowUp, Camera, CheckCircle2, CircleDot, Pause, RotateCcw, ScanFace, ShieldCheck} from 'lucide-react';
import {analyzeFaces, cropFace, faceBrightness, loadFaceEngine, snapshot, trackFaces} from './faceEngine';
import {playBeep, playCapture, unlockSound} from './feedback';
import {useCamera} from './useCamera';
import {CameraPicker, CameraView, EngineNotice} from './FaceParts';
import {POSES, framingCheck, headPose, poseCheck, prominentFaces, sameFace, steady} from './facePose';
import {descriptorDistance, largestFace, similarityPercent} from './faceMath';

/** How long a pose must be held before it is captured (ms). */
const HOLD_MS = 650;
/** Every angle must look like the frontal photo of the same person. */
const SAME_PERSON = 0.6;
/** After this long on one angle, offer to capture it by hand. */
const MANUAL_AFTER_MS = 12000;
/** Detector confidence required: strict for the frontal photo used for matching, lower for turned angles. */
const MIN_SCORE = {FRONT: 0.65, SIDE: 0.4};
/** Image-quality problems a manual capture may override (never a missing, extra, distant or off-centre face). */
const OVERRIDABLE = new Set(['unclear', 'dark', 'bright']);
const ARROWS = {left: ArrowLeft, right: ArrowRight, up: ArrowUp, down: ArrowDown};

/** Oval guide drawn in screen space over the mirrored video (viewBox matches the 4:3 camera). */
function Guide({state, hold, arrow, instruction}) {
 const cx = 320, cy = 228, rx = 122, ry = 162;
 // Ramanujan's approximation of the ellipse perimeter, for the hold-progress stroke.
 const perimeter = Math.PI * (3 * (rx + ry) - Math.sqrt((3 * rx + ry) * (rx + 3 * ry)));
 const Arrow = arrow ? ARROWS[arrow] : null;
 const arrowPosition = {left: {left: '9%', top: '44%'}, right: {right: '9%', top: '44%'}, up: {left: '50%', top: '4%'}, down: {left: '50%', bottom: '9%'}}[arrow];
 return <>
  <svg className={'face-guide is-' + state} viewBox="0 0 640 480" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
   <path className="face-guide-mask" fillRule="evenodd"
    d={`M0 0H640V480H0Z M${cx - rx} ${cy}a${rx} ${ry} 0 1 0 ${rx * 2} 0a${rx} ${ry} 0 1 0 ${-rx * 2} 0Z`}/>
   <ellipse className="face-guide-oval" cx={cx} cy={cy} rx={rx} ry={ry}/>
   <ellipse className="face-guide-hold" cx={cx} cy={cy} rx={rx} ry={ry} transform={`rotate(-90 ${cx} ${cy})`}
    strokeDasharray={`${perimeter * hold} ${perimeter}`}/>
  </svg>
  {instruction && <div className="face-guide-instruction" role="status" aria-live="polite">{instruction}</div>}
  {Arrow && <span className={'face-guide-arrow is-' + arrow} style={arrowPosition} aria-hidden="true"><Arrow size={34} strokeWidth={2.6}/></span>}
 </>;
}

function StepList({captures, current, capturing, onRetake, disabled}) {
 return <ol className="face-steps" aria-label="Các góc khuôn mặt">
  {POSES.map((pose, index) => {
   const capture = captures[pose.key], active = capturing && index === current;
   return <li key={pose.key} className={capture ? 'is-done' : active ? 'is-active' : ''}>
    <span className="face-step-thumb">{capture ? <img src={capture.photo} alt={'Góc ' + pose.label}/> : active ? <CircleDot size={18}/> : <span>{index + 1}</span>}</span>
    <div><b>{pose.label}</b><small>{capture ? 'Đã chụp' : active ? 'Đang chụp…' : 'Chờ chụp'}</small></div>
    {capture && !capturing && onRetake && <button type="button" className="admin-text-button" disabled={disabled} onClick={() => onRetake(pose.key)}><RotateCcw size={13}/>Chụp lại</button>}
    {capture && (capturing || !onRetake) && <CheckCircle2 size={17} className="face-step-check" aria-label="Đã chụp"/>}
   </li>;
  })}
 </ol>;
}

/**
 * Face ID-style registration: the camera captures five angles one after another (front, left, right, up, down)
 * as soon as the learner holds each pose inside the oval. Each capture keeps the descriptor and a face crop.
 */
export default function GuidedCapture({studentName, onSave, saving = false}) {
 const videoRef = useRef(null);
 const camera = useCamera(videoRef);
 const [engine, setEngine] = useState({state: 'idle', error: ''});
 const [phase, setPhase] = useState('idle');
 const [captures, setCaptures] = useState({});
 const [step, setStep] = useState(0);
 const [live, setLive] = useState({state: 'idle', hint: '', hold: 0});
 const [manual, setManual] = useState(false), [flash, setFlash] = useState(''), [error, setError] = useState('');
 const engineRef = useRef(null), runningRef = useRef(false), timerRef = useRef(0), tickRef = useRef(null);
 const stepRef = useRef(0), capturesRef = useRef({}), baselineRef = useRef(null), retakeRef = useRef(false);
 const previousBoxRef = useRef(null), holdRef = useRef(0), stepStartedRef = useRef(0), forceRef = useRef(false);

 useEffect(() => () => {runningRef.current = false; clearTimeout(timerRef.current);}, []);
 const schedule = delay => {clearTimeout(timerRef.current); timerRef.current = setTimeout(() => tickRef.current?.(), delay);};

 async function ensureEngine() {
  if (engineRef.current) return engineRef.current;
  setEngine({state: 'loading', error: ''});
  try {
   engineRef.current = await loadFaceEngine();
   setEngine({state: 'ready', error: ''});
   return engineRef.current;
  } catch (cause) {
   setEngine({state: 'error', error: cause.message});
   return null;
  }
 }

 function remember(next) {
  capturesRef.current = next;
  setCaptures(next);
 }

 function goTo(index) {
  stepRef.current = index;
  setStep(index);
  holdRef.current = 0;
  stepStartedRef.current = Date.now();
  forceRef.current = false;
  setManual(false);
 }

 /** mode: 'restart' (all five angles), 'resume' (the angles still missing) or the key of one angle to retake. */
 async function begin(mode = 'restart') {
  unlockSound();
  setError('');
  if (!(await ensureEngine())) return;
  if (!camera.live && !(await camera.start(camera.deviceId))) return;
  if (mode === 'restart' || mode === 'FRONT' || (mode === 'resume' && !capturesRef.current.FRONT)) {
   // A new frontal capture changes the baseline every other angle is measured against: start over.
   remember({});
   baselineRef.current = null;
   retakeRef.current = false;
   goTo(0);
  } else if (mode === 'resume') {
   retakeRef.current = false;
   goTo(Math.max(0, POSES.findIndex(pose => !capturesRef.current[pose.key])));
  } else {
   const next = {...capturesRef.current};
   delete next[mode];
   remember(next);
   retakeRef.current = true;
   goTo(POSES.findIndex(pose => pose.key === mode));
  }
  previousBoxRef.current = null;
  runningRef.current = true;
  setPhase('capturing');
  setLive({state: 'idle', hint: 'Đưa khuôn mặt vào khung oval', hold: 0});
  schedule(120);
 }

 function pause() {
  runningRef.current = false;
  clearTimeout(timerRef.current);
  setPhase(Object.keys(capturesRef.current).length ? 'paused' : 'idle');
  setLive({state: 'idle', hint: '', hold: 0});
 }

 function finish() {
  runningRef.current = false;
  clearTimeout(timerRef.current);
  camera.stop();
  setPhase('review');
  setLive({state: 'idle', hint: '', hold: 0});
  playBeep();
 }

 function nextMissing() {
  if (retakeRef.current) return -1;
  return POSES.findIndex(pose => !capturesRef.current[pose.key]);
 }

 tickRef.current = async () => {
  if (!runningRef.current) return;
  const video = videoRef.current, faceapi = engineRef.current;
  if (!video || video.readyState < 2 || !video.videoWidth || document.hidden) return schedule(200);
  const frame = snapshot(video), size = {width: frame.width, height: frame.height};
  const target = POSES[stepRef.current].key;
  let faces;
  try {
   // Low tracking threshold: a turned face is still followed (and judged below) instead of reported as missing.
   faces = await trackFaces(faceapi, frame, {scoreThreshold: 0.35});
  } catch (cause) {
   setLive({state: 'warning', hint: 'Lỗi nhận diện: ' + cause.message, hold: 0});
   return schedule(800);
  }
  if (!runningRef.current) return;
  const face = largestFace(faces);
  if (face) face.brightness = faceBrightness(frame, face.box);
  const framing = framingCheck(face, size, {faces: prominentFaces(faces, face), minScore: target === 'FRONT' ? MIN_SCORE.FRONT : MIN_SCORE.SIDE});
  const pose = face ? headPose(face.landmarks) : null;
  const check = framing.ok ? poseCheck(target, pose, baselineRef.current) : {ok: false, hint: framing.hint, progress: 0};
  const still = steady(previousBoxRef.current, face?.box, size.width);
  previousBoxRef.current = face?.box || null;
  const now = Date.now();
  // A face is in place (possibly with poor light or focus): after a while, staff may capture this angle by hand.
  const usable = framing.ok || OVERRIDABLE.has(framing.code);
  if (usable && !forceRef.current && now - stepStartedRef.current > MANUAL_AFTER_MS) setManual(true);
  const forced = forceRef.current && usable;
  const accepted = (framing.ok && check.ok) || forced;
  if (!accepted || !still) {
   holdRef.current = 0;
   setLive({state: framing.ok ? (check.progress > 0 ? 'progress' : 'idle') : framing.code === 'none' ? 'idle' : 'warning',
    hint: forced ? 'Giữ yên…' : !framing.ok ? framing.hint : check.hint, hold: 0, progress: check.progress});
   return schedule(50);
  }
  holdRef.current ||= now;
  const held = now - holdRef.current;
  setLive({state: 'ok', hint: 'Giữ yên…', hold: Math.min(1, held / HOLD_MS), progress: 1});
  if (held < HOLD_MS) return schedule(30);

  // Capture: describe exactly this frame.
  setLive({state: 'ok', hint: 'Đang chụp…', hold: 1, progress: 1});
  const described = sameFace(await analyzeFaces(faceapi, frame, {inputSize: 416, scoreThreshold: 0.4}).catch(() => []), face.box);
  if (!runningRef.current) return;
  if (!described) {
   holdRef.current = 0;
   setLive({state: 'warning', hint: 'Ảnh chưa đủ rõ, giữ yên thêm một chút', hold: 0});
   return schedule(300);
  }
  const front = capturesRef.current.FRONT;
  if (target !== 'FRONT' && front && descriptorDistance(front.descriptor, described.descriptor) > SAME_PERSON) {
   holdRef.current = 0;
   setLive({state: 'warning', hint: 'Khuôn mặt khác ảnh nhìn thẳng. Chỉ để học viên cần đăng ký trước camera.', hold: 0});
   return schedule(700);
  }
  const capture = {pose: target, descriptor: described.descriptor, photo: cropFace(frame, described.box), score: described.score,
   headPose: headPose(described.landmarks) || pose, manual: forced && !(framing.ok && check.ok)};
  if (target === 'FRONT') baselineRef.current = capture.headPose;
  remember({...capturesRef.current, [target]: capture});
  playCapture();
  setFlash('success');
  setTimeout(() => setFlash(''), 450);
  const next = nextMissing();
  if (next < 0) {
   if (POSES.every(item => capturesRef.current[item.key])) return finish();
   return pause();
  }
  goTo(next);
  previousBoxRef.current = null;
  setLive({state: 'idle', hint: POSES[next].instruction, hold: 0});
  schedule(450);
 };

 async function save() {
  setError('');
  const samples = POSES.map(pose => capturesRef.current[pose.key]).filter(Boolean)
   .map(({pose, descriptor, photo, score}) => ({pose, descriptor, photo, score, source: 'CAMERA'}));
  try {
   await onSave(samples);
  } catch (cause) {
   setError(cause.message);
  }
 }

 const count = POSES.filter(pose => captures[pose.key]).length;
 const capturing = phase === 'capturing';
 const target = POSES[step];
 const front = captures.FRONT;
 const weakest = front ? Math.min(...POSES.filter(pose => pose.key !== 'FRONT' && captures[pose.key])
  .map(pose => similarityPercent(descriptorDistance(front.descriptor, captures[pose.key].descriptor)))) : null;
 const complete = count === POSES.length;

 return <div className="face-guided">
  <div>
   <CameraView videoRef={videoRef} camera={camera} flash={flash} hint={capturing ? live.hint : ''}
    onStart={phase === 'review' ? undefined : () => begin(count ? 'resume' : 'restart')} startLabel="Bật camera & bắt đầu chụp">
    {camera.live && capturing && <Guide state={live.state} hold={live.hold || 0} arrow={live.state === 'ok' ? null : target.arrow}
     instruction={`${step + 1}/${POSES.length} · ${target.instruction}`}/>}
    {phase === 'review' && <div className="face-camera-idle face-review-cover">
     <ShieldCheck size={34}/>
     <p><b>Đã chụp đủ {POSES.length} góc khuôn mặt</b><br/>Kiểm tra ảnh bên cạnh rồi bấm “Lưu đăng ký”.</p>
    </div>}
   </CameraView>
   <div className="face-controls">
    <CameraPicker camera={camera} disabled={capturing}/>
    {capturing
     ? <>
      <button type="button" className="admin-secondary" onClick={pause}><Pause size={15}/>Tạm dừng</button>
      {manual && <button type="button" className="admin-secondary" onClick={() => {forceRef.current = true; setManual(false);}}><Camera size={15}/>Chụp thủ công góc này</button>}
     </>
     : phase !== 'review' && <button type="button" disabled={saving || engine.state === 'loading' || camera.state === 'starting'} onClick={() => begin(count ? 'resume' : 'restart')}>
      <ScanFace size={16}/>{engine.state === 'loading' ? 'Đang tải mô hình…' : count ? 'Tiếp tục chụp' : 'Bắt đầu chụp 5 góc'}</button>}
   </div>
   <EngineNotice state={engine.state} error={engine.error}/>
  </div>
  <aside className="face-guided-side">
   <div className="face-guided-head">
    <b>{complete ? 'Sẵn sàng lưu' : `${count}/${POSES.length} góc đã chụp`}</b>
    <div className="face-progress" role="progressbar" aria-label="Tiến độ chụp" aria-valuemin={0} aria-valuemax={POSES.length} aria-valuenow={count}><span style={{width: `${count * 100 / POSES.length}%`}}/></div>
   </div>
   <StepList captures={captures} current={step} capturing={capturing} disabled={saving}
    onRetake={phase === 'review' ? pose => begin(pose) : null}/>
   {phase === 'review' ? <div className="face-guided-review">
    {weakest !== null && <p className="face-muted">Các góc khớp cùng một người · độ tương đồng thấp nhất so với ảnh nhìn thẳng {weakest}%.</p>}
    {POSES.some(pose => captures[pose.key]?.manual) && <p className="face-muted">Có góc được chụp thủ công.</p>}
    {error && <div className="admin-message is-error" role="alert">{error}</div>}
    <div className="face-actions">
     <button type="button" className="admin-secondary" disabled={saving} onClick={() => begin('restart')}><RotateCcw size={15}/>Chụp lại từ đầu</button>
     <button type="button" disabled={saving || !complete} onClick={save}><ShieldCheck size={15}/>{saving ? 'Đang lưu…' : 'Lưu đăng ký'}</button>
    </div>
   </div> : <ul className="face-guided-tips">
    <li>Một người trong khung, mặt nằm gọn trong oval.</li>
    <li>Đứng nơi đủ sáng, không ngược sáng; bỏ khẩu trang, kính râm.</li>
    <li>Làm theo hướng dẫn trên màn hình; mỗi góc tự chụp khi bạn giữ yên.</li>
   </ul>}
   <p className="face-muted face-guided-note">Đăng ký cho <b>{studentName}</b>. Mỗi tài khoản chỉ đăng ký khuôn mặt một lần.</p>
  </aside>
 </div>;
}
