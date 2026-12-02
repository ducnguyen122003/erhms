import {Camera, CameraOff, RefreshCw, TriangleAlert} from 'lucide-react';
import {faceEngineBackend} from './faceEngine';

export const initials = name => (name || '').trim().split(/\s+/).slice(-2).map(part => part[0]).join('').toUpperCase() || 'HV';
export const photoUrl = id => `/api/workspace/face/samples/${encodeURIComponent(id)}/photo`;

export function FaceAvatar({photoId, name, large = false}) {
 return <span className={'face-avatar' + (large ? ' is-large' : '')} aria-hidden="true">
  {photoId ? <img src={photoUrl(photoId)} alt="" loading="lazy"/> : initials(name)}
 </span>;
}

/** Webcam preview with the face-frame overlay. The <video> is always mounted so the camera hook can attach to it. */
export function CameraView({videoRef, canvasRef, camera, scanning = false, flash = '', hint = '', badge = '', onStart, startLabel = 'Bật camera', children}) {
 return <div className={'face-camera' + (flash ? ' is-' + flash : '')}>
  <video ref={videoRef} muted playsInline aria-label="Hình ảnh từ camera"/>
  <canvas ref={canvasRef} aria-hidden="true"/>
  {camera.live && scanning && <span className="face-scan-line" aria-hidden="true"/>}
  {camera.live && badge && <span className="face-camera-badge"><i aria-hidden="true"/>{badge}</span>}
  {camera.live && hint && <span className="face-camera-hint" role="status">{hint}</span>}
  {!camera.live && <div className="face-camera-idle">
   {camera.state === 'starting'
    ? <><RefreshCw size={28} className="erhms-spinning"/><p>Đang mở camera… Hãy chọn “Cho phép” nếu trình duyệt hỏi quyền.</p></>
    : <><CameraOff size={30}/><p>{camera.error || 'Camera đang tắt.'}</p>{onStart && <button type="button" onClick={onStart}><Camera size={16}/>{startLabel}</button>}</>}
  </div>}
  {children}
 </div>;
}

/** Model loading progress, load errors, and a hint when the browser has no GPU acceleration. */
export function EngineNotice({state, error}) {
 if (state === 'loading') return <p className="face-muted" role="status"><RefreshCw size={13} className="erhms-spinning"/> Đang tải mô hình nhận diện (khoảng 7 MB, chỉ tải lần đầu)…</p>;
 if (state === 'error') return <div className="admin-message is-error" role="alert">{error}</div>;
 if (state === 'ready' && faceEngineBackend() === 'cpu') return <div className="face-banner" role="status"><TriangleAlert size={16}/>
  <span>Trình duyệt chưa bật tăng tốc đồ họa (WebGL) nên nhận diện chạy bằng CPU, mỗi lượt quét mất 1–3 giây. Bật “Sử dụng tăng tốc phần cứng” trong cài đặt Chrome/Edge rồi tải lại trang để quét nhanh hơn.</span></div>;
 return null;
}

/** Headline numbers in the workspace's stat-tile style; values arrive already formatted. */
export function StatRow({items}) {
 return <section className="admin-stats" aria-label="Các chỉ số tổng quan">
  {items.map(({label, value, icon: Icon}) => <article key={label}><div><span>{label}</span><strong>{value}</strong></div><i><Icon size={18}/></i></article>)}
 </section>;
}

export function CameraPicker({camera, disabled}) {
 if (camera.devices.length < 2) return null;
 return <label>Camera
  <select value={camera.deviceId} disabled={disabled} onChange={event => camera.start(event.target.value)}>
   {camera.devices.map(device => <option key={device.id} value={device.id}>{device.label}</option>)}
  </select>
 </label>;
}
