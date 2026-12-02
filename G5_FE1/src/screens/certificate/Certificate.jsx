import {useEffect, useId, useMemo, useState} from 'react';
import {Building2} from 'lucide-react';
import QRCode from 'qrcode';
import {percent, rosettePaths, score, shortDate, signatureName, vietnameseDate} from './certificateFormat';
import './certificate.css';

const ROSETTE = rosettePaths();

function Seal({center}) {
 const ring = `${center.toUpperCase()} · CHỨNG CHỈ HOÀN THÀNH · `;
 // The screen copy and the hidden print copy are both in the page, so each seal needs its own path id.
 const id = 'cert-seal-' + useId().replace(/[^A-Za-z0-9_-]/g, '');
 return <svg className="cert-seal" viewBox="0 0 200 200" aria-hidden="true">
  <defs><path id={id} d="M100 100 m-74 0 a74 74 0 1 1 148 0 a74 74 0 1 1 -148 0"/></defs>
  <circle cx="100" cy="100" r="98" className="cert-seal-outer"/>
  <circle cx="100" cy="100" r="91" className="cert-seal-line"/>
  <circle cx="100" cy="100" r="58" className="cert-seal-line"/>
  <text className="cert-seal-ring"><textPath href={'#' + id} textLength="462" lengthAdjust="spacingAndGlyphs">{ring}</textPath></text>
  <text x="100" y="94" textAnchor="middle" className="cert-seal-brand">BK-VTCMS</text>
  <text x="100" y="114" textAnchor="middle" className="cert-seal-caption">ĐÀO TẠO NGHỀ</text>
  <path className="cert-seal-star" d="M100 124l2.4 5 5.4.6-4 3.7 1.1 5.3-4.9-2.7-4.9 2.7 1.1-5.3-4-3.7 5.4-.6z"/>
 </svg>;
}

function VerifyCode({url}) {
 const [svg, setSvg] = useState('');
 useEffect(() => {
  let alive = true;
  QRCode.toString(url, {type: 'svg', margin: 0, errorCorrectionLevel: 'M', color: {dark: '#173d33', light: '#ffffff'}})
   .then(value => { if (alive) setSvg(value); }).catch(() => { if (alive) setSvg(''); });
  return () => { alive = false; };
 }, [url]);
 // The markup comes from the QR library for our own verification URL.
 return svg ? <span className="cert-qr" role="img" aria-label="Mã QR xác minh chứng chỉ" dangerouslySetInnerHTML={{__html: svg}}/> : <span className="cert-qr"/>;
}

/** The printable completion certificate. Sizes scale with the sheet width, so the same markup prints on A4 landscape. */
export default function Certificate({certificate, verifyHref}) {
 const center = certificate.centerName || 'Trung tâm đào tạo BK-VTCMS';
 const signature = signatureName(certificate.signerName);
 const attendance = certificate.totalSessions
  ? `${certificate.attendedSessions}/${certificate.totalSessions} buổi (${percent(certificate.attendancePercent)})` : '—';
 const facts = useMemo(() => [
  ['Lớp học', [certificate.classCode, certificate.className].filter(Boolean).join(' · ') || '—'],
  ['Giảng viên', certificate.lecturerName || '—'],
  ['Chuyên cần', attendance],
  ['Điểm kiểm tra cuối kỳ', score(certificate.finalScore)],
  ['Điểm tổng kết', score(certificate.totalScore)],
  ['Xếp loại', certificate.classification || '—']
 ], [certificate, attendance]);
 const months = certificate.durationMonths;
 return <article className="cert-frame" aria-label={`Chứng chỉ ${certificate.certificateNumber}`}>
  <div className="cert-sheet">
   <aside className="cert-band">
    <div className="cert-band-top"><Seal center={center}/></div>
    <div className="cert-ribbon">{months ? `Khóa ${months} tháng` : 'Đào tạo nghề'}</div>
    <dl className="cert-facts">
     {facts.map(([label, value]) => <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}
    </dl>
   </aside>
   <svg className="cert-rosette" viewBox="-1 -1 2 2" aria-hidden="true">
    {ROSETTE.map((path, index) => <path key={index} d={path}/>)}
   </svg>
   <section className="cert-main">
    <header className="cert-head">
     <div className="cert-logo">
      <span className="cert-logo-mark"><Building2 strokeWidth={1.6}/></span>
      <span><b>BK-VTCMS</b><small>{center}</small></span>
     </div>
    </header>
    <div className="cert-signature">
     <span className="cert-signature-hand" aria-hidden="true">{signature}</span>
     <svg className="cert-signature-flourish" viewBox="0 0 120 14" aria-hidden="true"><path d="M2 10c20-8 34 6 52-1s30-9 64-4"/></svg>
     <b>{certificate.signerName || 'Ban Giám đốc'}, {certificate.signerTitle || 'Quản lý đào tạo'}</b>
     <span>{center}</span>
    </div>
    <div className="cert-body">
     <p className="cert-date">{vietnameseDate(certificate.completedOn)}</p>
     <h2 className="cert-name">{certificate.studentName}</h2>
     <p className="cert-lead">đã hoàn thành chương trình đào tạo nghề</p>
     <h3 className="cert-course">{certificate.courseName}</h3>
     <p className="cert-text">
      Trong chương trình này, học viên đã được trang bị kiến thức nền tảng và rèn luyện kỹ năng thực hành của nghề
      {months ? ` trong ${months} tháng` : ''} tại {center}. Học viên đã tham gia {attendance === '—' ? 'các buổi học' : attendance} theo
      lịch đào tạo, hoàn thành các bài kiểm tra theo quy định với điểm tổng kết {score(certificate.totalScore)}
      {certificate.classification ? `, xếp loại ${certificate.classification}` : ''}. Chứng chỉ xác nhận học viên đủ điều kiện
      hoàn thành khóa học và có thể sử dụng kết quả này cho mục đích học tập, việc làm.
     </p>
    </div>
    <footer className="cert-foot">
     <p className="cert-fine">
      Chứng chỉ xác nhận học viên đã hoàn thành chương trình đào tạo do {center} tổ chức, đạt điểm kiểm tra cuối kỳ
      trên 4 và điểm tổng kết từ 5 trở lên. Số hiệu: <b>{certificate.certificateNumber}</b>
      {certificate.studentCode ? <> · Mã học viên: {certificate.studentCode}</> : null}
      {certificate.dateOfBirth ? <> · Ngày sinh: {shortDate(certificate.dateOfBirth)}</> : null}.
      Chứng chỉ được cấp điện tử trên hệ thống BK-VTCMS.
     </p>
     <div className="cert-verify">
      <VerifyCode url={verifyHref}/>
      <p>Xác minh chứng chỉ tại:<br/><a href={verifyHref} target="_blank" rel="noreferrer">{verifyHref}</a></p>
     </div>
    </footer>
   </section>
  </div>
 </article>;
}
