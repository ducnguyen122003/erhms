import {useEffect, useRef, useState} from 'react';
import {KeyRound, Maximize2, RefreshCw, Users, X} from 'lucide-react';
import {api} from '../../api';
import {clock} from './faceMath';
import './face.css';

const endpoint = sessionId => `/api/workspace/face/sessions/${encodeURIComponent(sessionId)}/code`;

function CodeDigits({code, projected = false}) {
 return <div className={'face-code' + (projected ? ' is-projected' : '')}>
  <span className="admin-sr-only">Mã điểm danh: {code.split('').join(' ')}</span>
  {code.split('').map((char, index) => <span key={index} aria-hidden="true">{char}</span>)}
 </div>;
}

/** Big-screen view for a projector: Escape or leaving fullscreen closes it. */
function CodeProjector({code, title, counts, onClose}) {
 const ref = useRef(null);
 useEffect(() => {
  const element = ref.current;
  let entered = false;
  element?.focus();
  element?.requestFullscreen?.().then(() => {entered = true;}).catch(() => {});
  const onKey = event => {if (event.key === 'Escape') onClose();};
  const onFullscreen = () => {if (entered && !document.fullscreenElement) onClose();};
  document.addEventListener('keydown', onKey);
  document.addEventListener('fullscreenchange', onFullscreen);
  return () => {
   document.removeEventListener('keydown', onKey);
   document.removeEventListener('fullscreenchange', onFullscreen);
   if (document.fullscreenElement === element) document.exitFullscreen().catch(() => {});
  };
 }, [onClose]);
 return <div className="face-code-projector" ref={ref} tabIndex={-1} role="dialog" aria-modal="true" aria-label="Chiếu mã điểm danh">
  <button type="button" className="face-code-close" onClick={onClose} aria-label="Đóng"><X size={22}/></button>
  <p>{title}</p>
  <CodeDigits code={code} projected/>
  <p>Mở <b>Điểm danh bằng mã</b> trên tài khoản học viên → nhập mã → quét khuôn mặt</p>
  <small>{counts.attended}/{counts.total} học viên đã điểm danh</small>
 </div>;
}

/**
 * Today's self check-in code for a session, shown on the lecturer's attendance screens. The code is created on first
 * view of the day; counts refresh every few seconds so the lecturer sees learners checking in from their own devices.
 */
export default function CheckInCodeCard({sessionId, sessionTitle, sessionVersion, onReload, onLogout}) {
 const [data, setData] = useState(null), [error, setError] = useState(''), [busy, setBusy] = useState(false);
 const [notice, setNotice] = useState(''), [projecting, setProjecting] = useState(false);

 useEffect(() => {
  let alive = true;
  setError('');
  api(endpoint(sessionId), {method: 'POST'}).then(result => {if (alive) setData(result);}).catch(cause => {
   if (!alive) return;
   if (cause.status === 401) onLogout?.(); else setError(cause.message);
  });
  return () => {alive = false;};
 }, [sessionId, onLogout]);

 useEffect(() => {
  if (!data?.available) return undefined;
  const timer = setInterval(() => {
   if (document.hidden) return;
   api(endpoint(sessionId)).then(setData).catch(cause => {if (cause.status === 401) onLogout?.();});
  }, 5000);
  return () => clearInterval(timer);
 }, [sessionId, data?.available, onLogout]);

 async function regenerate() {
  setBusy(true);
  setNotice('');
  try {
   const result = await api(endpoint(sessionId) + '/regenerate', {method: 'POST'});
   setData(result);
   setNotice(result.notice || '');
  } catch (cause) {
   if (cause.status === 401) onLogout?.(); else setError(cause.message);
  } finally {
   setBusy(false);
  }
 }

 if (error) return <div className="face-ui"><div className="face-code-card is-muted" role="alert"><KeyRound size={16}/>{error}</div></div>;
 if (!data) return <div className="face-ui"><div className="face-code-card is-muted" role="status"><RefreshCw size={15} className="erhms-spinning"/>Đang lấy mã điểm danh…</div></div>;
 if (!data.available) return <div className="face-ui"><div className="face-code-card is-muted"><KeyRound size={16}/>{data.message}</div></div>;
 const counts = data.counts;
 const changed = sessionVersion !== undefined && sessionVersion !== null && Number(data.sessionVersion) > Number(sessionVersion);
 return <div className="face-ui">
  <section className="face-code-card" aria-label="Mã điểm danh hôm nay">
   <header>
    <span className="face-code-icon"><KeyRound size={18}/></span>
    <div><b>Mã điểm danh hôm nay</b><small>{data.message}</small></div>
   </header>
   <CodeDigits code={data.code}/>
   <p className="face-muted">Học viên mở mục <b>Điểm danh bằng mã</b> trên tài khoản của mình, nhập mã rồi quét khuôn mặt. Sau {clock(data.lateAfter)} ghi nhận “Đi muộn”.</p>
   <div className="face-code-stats" role="status"><Users size={14}/>{counts.attended}/{counts.total} học viên đã điểm danh · {counts.selfChecked} tự điểm danh bằng mã</div>
   {changed && onReload && <div className="face-banner is-success"><RefreshCw size={16}/><span>Có học viên vừa điểm danh. <button type="button" className="admin-text-button" onClick={onReload}>Tải lại danh sách</button></span></div>}
   {notice && <p className="face-muted" role="status">{notice}</p>}
   <div className="face-actions">
    <button type="button" onClick={() => setProjecting(true)}><Maximize2 size={15}/>Chiếu mã</button>
    <button type="button" className="admin-secondary" disabled={busy} onClick={regenerate}><RefreshCw size={15}/>{busy ? 'Đang đổi…' : 'Đổi mã'}</button>
   </div>
  </section>
  {projecting && <CodeProjector code={data.code} title={sessionTitle} counts={counts} onClose={() => setProjecting(false)}/>}
 </div>;
}
