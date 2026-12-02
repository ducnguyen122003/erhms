import {useEffect, useState} from 'react';
import {createPortal} from 'react-dom';
import {ArrowLeft, Award, CheckCircle2, CircleX, Copy, ExternalLink, Hourglass, Info, Printer, UserRoundX} from 'lucide-react';
import {api} from '../../api';
import {AdminLoading, AdminMessage, AdminPage} from '../../admin/AdminUI';
import {dashboardRoles} from '../../roles';
import {screenPath} from '../access';
import Certificate from '../certificate/Certificate';
import {CERTIFICATE_REQUIREMENTS, certificateFileName, certificateStates, localDate, requirementChecks, score, shortDate, verifyUrl} from '../certificate/certificateFormat';
import '../face/face.css';
import '../certificate/certificate.css';

export default function StudentCertificates(props) {
 return props.accountId ? <CertificateDetail {...props} id={props.accountId}/> : <CertificateList {...props}/>;
}

function Page({user, children, description}) {
 return <AdminPage title="Chứng chỉ" eyebrow={dashboardRoles[user.role]?.category} code="StudentCertificates"
  description={description || CERTIFICATE_REQUIREMENTS}>
  <div className="face-ui">{children}</div>
 </AdminPage>;
}

function useLoad(path, onLogout) {
 const [data, setData] = useState(null), [error, setError] = useState(''), [revision, setRevision] = useState(0);
 useEffect(() => {
  const controller = new AbortController();
  setError('');
  api(path, {signal: controller.signal}).then(value => { if (!controller.signal.aborted) setData(value); }).catch(cause => {
   if (controller.signal.aborted) return;
   if (cause.status === 401) onLogout(); else setError(cause.message);
  });
  return () => controller.abort();
 }, [path, revision, onLogout]);
 return {data, error, retry: () => setRevision(value => value + 1)};
}

const stateIcons = {ISSUED: Award, PENDING_ISSUE: Hourglass, AWAITING: Hourglass, IN_PROGRESS: Hourglass, FAILED: CircleX, WITHDRAWN: UserRoundX};
const period = item => item.startsAt ? `${localDate(item.startsAt)} – ${localDate(item.endsAt)}` : 'Chưa có lịch học';

function CourseCard({item, onOpen}) {
 const state = certificateStates[item.state] || certificateStates.IN_PROGRESS, Icon = stateIcons[item.state] || Hourglass;
 const checks = requirementChecks(item.progress, item.completion);
 const issued = item.state === 'ISSUED';
 return <article className={'certs-card is-' + state.tone}>
  <span className="certs-card-icon" aria-hidden="true"><Icon size={24}/></span>
  <div className="certs-card-body">
   <div className="certs-card-title">
    <div><h2>{item.courseName}</h2><p className="face-muted">{[item.classCode, item.className].filter(Boolean).join(' · ')} · {period(item)}</p></div>
    <span className={'face-chip is-' + state.tone}>{state.label}</span>
   </div>
   {issued ? <dl className="certs-summary">
    <div><dt>Số hiệu</dt><dd>{item.certificate.number}</dd></div>
    <div><dt>Ngày hoàn thành</dt><dd>{shortDate(item.certificate.completedOn)}</dd></div>
    <div><dt>Điểm tổng kết</dt><dd>{score(item.certificate.totalScore)}</dd></div>
    <div><dt>Xếp loại</dt><dd>{item.certificate.classification || '—'}</dd></div>
   </dl> : <>
    <p className="certs-note">{item.state === 'FAILED' ? 'Kết quả khóa học chưa đạt điều kiện hoàn thành nên không được cấp chứng chỉ.'
     : item.state === 'WITHDRAWN' ? 'Bạn đã thôi học khóa này nên không được cấp chứng chỉ.'
      : item.state === 'PENDING_ISSUE' ? 'Bạn đã hoàn thành khóa học. Chứng chỉ đang được cấp, vui lòng tải lại trang.'
       : item.state === 'AWAITING' ? 'Bạn đã đạt yêu cầu về điểm. Chứng chỉ sẽ được cấp khi bạn hoàn tất các điều kiện còn lại.'
        : 'Chứng chỉ được cấp tự động khi bạn đủ tất cả điều kiện dưới đây.'}</p>
    {checks.length > 0 && <ul className="certs-checks" aria-label="Điều kiện hoàn thành khóa học">
     {checks.map(check => <li key={check.key} className={check.info ? 'is-info' : check.met ? 'is-met' : item.state === 'FAILED' ? 'is-missed' : ''}>
      {check.info ? <Info size={15} aria-hidden="true"/> : check.met ? <CheckCircle2 size={15} aria-hidden="true"/> : <span className="certs-dot" aria-hidden="true"/>}
      <span>{check.label}</span><b>{check.value}</b>{!check.info && <span className="sr-only">{check.met ? 'Đã đạt' : 'Chưa đạt'}</span>}
     </li>)}
    </ul>}
   </>}
  </div>
  {issued && <button type="button" className="certs-open" onClick={() => onOpen(item.certificate.id)}><Award size={16}/>Xem chứng chỉ</button>}
 </article>;
}

function CertificateList({user, onNavigate, onLogout}) {
 const {data, error, retry} = useLoad('/api/workspace/certificates', onLogout);
 if (!data) return <Page user={user}><AdminLoading error={error} onRetry={retry}/></Page>;
 return <Page user={user}>
  <section className="certs-overview" aria-label="Tổng quan chứng chỉ">
   <div><Award size={22} aria-hidden="true"/><span><b>{data.issued}</b> chứng chỉ đã được cấp</span></div>
   <p>{data.total ? `Bạn đã tham gia ${data.total} khóa học.` : ''} Mỗi khóa học đạt điều kiện tốt nghiệp được cấp một chứng chỉ có mã QR để xác minh.</p>
  </section>
  {data.items.length === 0 ? <div className="admin-empty"><p>Bạn chưa tham gia khóa học nào nên chưa có chứng chỉ.</p></div>
   : <div className="certs-list">{data.items.map(item => <CourseCard key={item.enrollmentId} item={item} onOpen={id => onNavigate(screenPath('StudentCertificates', id))}/>)}</div>}
 </Page>;
}

function CertificateDetail({user, id, onNavigate, onLogout}) {
 const {data, error, retry} = useLoad('/api/workspace/certificates/' + encodeURIComponent(id), onLogout);
 const [notice, setNotice] = useState(''), [copyError, setCopyError] = useState('');
 const [portal] = useState(() => {
  const node = document.createElement('div');
  node.className = 'cert-print-portal';
  return node;
 });
 useEffect(() => {
  document.body.appendChild(portal);
  // Ctrl+P on this page also prints only the certificate.
  const before = () => document.body.classList.add('cert-print-mode');
  const after = () => document.body.classList.remove('cert-print-mode');
  window.addEventListener('beforeprint', before);
  window.addEventListener('afterprint', after);
  return () => {
   window.removeEventListener('beforeprint', before);
   window.removeEventListener('afterprint', after);
   after();
   portal.remove();
  };
 }, [portal]);
 const back = <button type="button" className="admin-text-button certs-back" onClick={() => onNavigate(screenPath('StudentCertificates'))}><ArrowLeft size={15}/>Danh sách chứng chỉ</button>;
 if (!data) return <Page user={user}>{back}<AdminLoading error={error} onRetry={retry}/></Page>;
 const href = verifyUrl(window.location.origin, data.verifyPath);

 function print() {
  const title = document.title;
  document.title = certificateFileName(data.certificateNumber);
  document.body.classList.add('cert-print-mode');
  window.print();
  document.title = title;
 }

 async function copy() {
  setNotice(''); setCopyError('');
  try {
   await navigator.clipboard.writeText(href);
   setNotice('Đã sao chép liên kết xác minh chứng chỉ.');
  } catch {
   setCopyError('Không sao chép được. Bạn có thể chọn và sao chép liên kết in trên chứng chỉ.');
  }
 }

 return <Page user={user} description={`Chứng chỉ hoàn thành khóa ${data.courseName}. Bấm "In / Lưu PDF" và chọn "Lưu dưới dạng PDF" để tải chứng chỉ về máy.`}>
  <div className="certs-toolbar">
   {back}
   <div className="face-actions">
    <button type="button" onClick={print}><Printer size={16}/>In / Lưu PDF</button>
    <button type="button" className="admin-secondary" onClick={copy}><Copy size={16}/>Sao chép liên kết xác minh</button>
    <a className="certs-link" href={href} target="_blank" rel="noreferrer"><ExternalLink size={15}/>Mở trang xác minh</a>
   </div>
  </div>
  <AdminMessage error={copyError} notice={notice}/>
  <div className="certs-stage"><Certificate certificate={data} verifyHref={href}/></div>
  <p className="face-muted certs-meta">Số hiệu <b>{data.certificateNumber}</b> · Mã xác minh <b>{data.verificationCode}</b> · Cấp ngày {localDate(data.issuedAt)}</p>
  {createPortal(<Certificate certificate={data} verifyHref={href}/>, portal)}
 </Page>;
}
