import {useEffect, useState} from 'react';
import {ArrowRight, BadgeCheck, Building2, SearchCheck, ShieldAlert} from 'lucide-react';
import {api} from '../../api';
import {screenPath} from '../access';
import {localDate, shortDate} from '../certificate/certificateFormat';
import '../public.css';
import '../certificate/certificate.css';

const normalize = value => String(value || '').toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 12);

/** Public check of a completion certificate, opened from the QR code printed on it. */
export default function CertificateVerify({id, onNavigate}) {
 const code = normalize(id);
 const [typed, setTyped] = useState(code), [result, setResult] = useState(null), [state, setState] = useState(code ? 'loading' : 'idle');
 useEffect(() => {
  setTyped(code);
  if (!code) { setState('idle'); setResult(null); return; }
  const controller = new AbortController();
  setState('loading');
  api('/api/public/certificates/' + code, {signal: controller.signal})
   .then(value => { if (!controller.signal.aborted) { setResult(value); setState('valid'); } })
   .catch(cause => { if (!controller.signal.aborted) { setResult(null); setState(cause.status === 404 ? 'invalid' : 'error'); } });
  return () => controller.abort();
 }, [code]);
 const go = (next, key) => onNavigate(screenPath(next, key));
 function submit(event) {
  event.preventDefault();
  const next = normalize(typed);
  if (next) go('CertificateVerify', next);
 }
 return <div className="erhms-public">
  <header className="public-header">
   <a className="public-logo" href="/public/HomePage" onClick={e => { e.preventDefault(); go('HomePage'); }}><Building2 size={28}/><span><b>BK-VTCMS</b><small>TRUNG TÂM ĐÀO TẠO</small></span></a>
   <nav className="verify-nav" aria-label="Điều hướng công khai"><a href="/public/HomePage" onClick={e => { e.preventDefault(); go('HomePage'); }}>Trang chủ</a><a href={screenPath('Train')} onClick={e => { e.preventDefault(); go('Train'); }}>Đào tạo</a></nav>
   <a className="public-login" href="/login">Đăng nhập<ArrowRight size={14}/></a>
  </header>
  <main id="public-main" className="verify-page">
   <span className="verify-eyebrow">XÁC MINH CHỨNG CHỈ</span>
   <h1>Kiểm tra chứng chỉ hoàn thành khóa học</h1>
   <p className="verify-lead">Quét mã QR hoặc nhập mã xác minh 12 ký tự in ở góc dưới bên phải chứng chỉ.</p>
   <form className="verify-form" onSubmit={submit}>
    <label htmlFor="verify-code">Mã xác minh</label>
    <div><input id="verify-code" value={typed} maxLength={16} autoComplete="off" spellCheck={false} placeholder="VD: K7QM2XPA9D3B"
     onChange={event => setTyped(event.target.value.toUpperCase())}/><button type="submit"><SearchCheck size={16}/>Kiểm tra</button></div>
   </form>
   {state === 'loading' && <p className="verify-status" role="status">Đang kiểm tra chứng chỉ…</p>}
   {state === 'valid' && result && <section className="verify-card is-valid" aria-live="polite">
    <header><BadgeCheck size={30} aria-hidden="true"/><div><strong>Chứng chỉ hợp lệ</strong><span>Do {result.centerName} cấp trên hệ thống BK-VTCMS</span></div></header>
    <dl>
     <div><dt>Học viên</dt><dd>{result.studentName}</dd></div>
     <div><dt>Khóa học</dt><dd>{result.courseName}{result.durationMonths ? ` · ${result.durationMonths} tháng` : ''}</dd></div>
     <div><dt>Ngày hoàn thành</dt><dd>{shortDate(result.completedOn)}</dd></div>
     <div><dt>Xếp loại</dt><dd>{result.classification || '—'}</dd></div>
     <div><dt>Số hiệu chứng chỉ</dt><dd>{result.certificateNumber}</dd></div>
     <div><dt>Ngày cấp</dt><dd>{localDate(result.issuedAt)}</dd></div>
    </dl>
    <p>Đối chiếu họ tên và số hiệu với bản chứng chỉ bạn nhận được. Nếu thông tin khác nhau, chứng chỉ đó không do trung tâm cấp.</p>
   </section>}
   {(state === 'invalid' || state === 'error') && <section className="verify-card is-invalid" role="alert">
    <header><ShieldAlert size={30} aria-hidden="true"/><div><strong>{state === 'invalid' ? 'Không tìm thấy chứng chỉ' : 'Chưa kiểm tra được chứng chỉ'}</strong>
     <span>{state === 'invalid' ? `Mã ${code} không khớp với chứng chỉ nào do trung tâm cấp. Hãy kiểm tra lại từng ký tự.` : 'Không kết nối được máy chủ. Vui lòng thử lại sau.'}</span></div></header>
   </section>}
  </main>
  <footer className="public-footer"><span><b>BK-VTCMS</b> · Một hành trình học nghề</span><a href={screenPath('Contact')} onClick={e => { e.preventDefault(); go('Contact'); }}>Liên hệ tư vấn</a><a href="/login">Không gian làm việc</a></footer>
 </div>;
}
