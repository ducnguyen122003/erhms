import {useEffect, useState} from 'react';
import {ArrowLeft, ArrowUpRight} from 'lucide-react';
import {api} from '../../api';
import {AdminFormFooter, AdminLoading, AdminMessage, AdminPage, formatTime} from '../../admin/AdminUI';
import {dashboardRoles} from '../../roles';
import {screenPath} from '../access';
import {display} from '../definitions';
import {displayRefundMoney, refundMethodNames} from '../EquipmentRefund';
import '../screens.css';

const code = 'StudentDepositRefund';
const bankFields = [
 {key: 'accountHolder', label: 'Tên chủ tài khoản', maxLength: 160},
 {key: 'bankName', label: 'Tên ngân hàng', maxLength: 120},
 {key: 'accountNumber', label: 'Số tài khoản ngân hàng', maxLength: 34, pattern: '[0-9]{4,34}', inputMode: 'numeric'},
];

export default function StudentDepositRefund({accountId, user, onNavigate, onLogout, onChanged}) {
 const path = '/api/workspace' + screenPath(code, accountId);
 const [data, setData] = useState(null);
 const [revision, setRevision] = useState(0);
 const [error, setError] = useState('');
 const [notice, setNotice] = useState('');
 const [fieldErrors, setFieldErrors] = useState({});
 const [stale, setStale] = useState(false);
 const [busy, setBusy] = useState(false);
 const back = () => onNavigate(screenPath(code));

 useEffect(() => {
  const controller = new AbortController();
  api(path, {signal: controller.signal}).then(result => {
   if (!controller.signal.aborted) setData(result);
  }).catch(cause => {
   if (controller.signal.aborted) return;
   if (cause.status === 401) onLogout();
   else setError(cause.message);
  });
  return () => controller.abort();
 }, [path, revision, onLogout]);

 function reload() {
  setError('');
  setFieldErrors({});
  setStale(false);
  setData(null);
  setRevision(value => value + 1);
 }

 async function submit(values) {
  if (busy) return;
  setError('');
  setFieldErrors({});
  setNotice('');
  setBusy(true);
  try {
   const result = await api(path, {method: 'POST', body: JSON.stringify({...values, version: data.record.version})});
   setNotice(result.notice);
   reload();
   onChanged?.();
  } catch (cause) {
   if (cause.status === 401) onLogout();
   else {
    setError(cause.message);
    setFieldErrors(cause.fields || {});
    setStale(cause.status === 409);
   }
  } finally {
   setBusy(false);
  }
 }

 return <AdminPage title="Hoàn tiền cọc" description="Chọn cách nhận tiền cọc thiết bị và theo dõi kết quả hoàn tiền."
  eyebrow={dashboardRoles[user.role]?.category} code={code}>
  {data && <AdminMessage error={error} notice={notice}/>}
  {!data ? <AdminLoading error={error} onRetry={reload}/> : data.record ? <>
   <RefundSummary data={data}/>
   {data.context.canChoose && <ReceivingForm preference={data.preference} busy={busy} fieldErrors={fieldErrors}
    stale={stale} onBack={back} onReload={reload} onSubmit={submit}/>}
  </> : <RefundList items={data.items} onOpen={id => onNavigate(screenPath(code, id))}/>}
  {accountId && !data?.context?.canChoose && <button className="admin-secondary" type="button" onClick={back}><ArrowLeft size={15}/>Danh sách hợp đồng</button>}
 </AdminPage>;
}

function RefundList({items, onOpen}) {
 return items.length ? <section className="admin-card admin-table-scroll">
  <table className="admin-table">
   <thead><tr><th>Hợp đồng</th><th>Khóa học</th><th>Cọc đã xác nhận</th><th>Trạng thái</th><th>Thao tác</th></tr></thead>
   <tbody>{items.map(item => <tr key={item.id}>
    <td>{item.code}</td><td>{item.courseName}</td><td>{displayRefundMoney(item.depositPaid)}</td><td>{display(item.refundStage, 'refundStage')}</td>
    <td><button type="button" className="admin-text-button" onClick={() => onOpen(item.id)}>Xem chi tiết<ArrowUpRight size={14}/></button></td>
   </tr>)}</tbody>
  </table>
 </section> : <section className="admin-card screen-settlement"><p>Chưa có hợp đồng nào có tiền cọc đã được xác nhận.</p></section>;
}

function RefundSummary({data: {record, context, preference, settlement}}) {
 const refund = context.settled ? settlement.refundAmount ?? record.refundPaid : context.refundAmount;
 const receiving = context.settled ? settlement.paymentMethod : preference.paymentMethod;
 return <section className="admin-card screen-settlement">
  <h2>Hợp đồng {record.code}</h2>
  {record.courseName && <p className="admin-muted">{record.courseName}</p>}
  <div>
   <span>Cọc đã xác nhận<strong>{displayRefundMoney(context.depositAmount)}</strong></span>
   <span>{context.settled ? 'Đã hoàn' : 'Dự kiến hoàn'}<strong>{displayRefundMoney(refund)}</strong></span>
   {receiving && <span>Hình thức nhận tiền<strong>{refundMethodNames[receiving]}</strong></span>}
  </div>
  {context.settled ? <p>Đã quyết toán{settlement.createdAt ? ` ngày ${formatTime(settlement.createdAt)}` : ''}.</p>
   : !context.canChoose ? <p>{context.choiceReason}</p>
   : preference.submittedAt && <p className="admin-muted">Đã gửi thông tin nhận tiền cho kế toán lúc {formatTime(preference.submittedAt)}.</p>}
  {context.canChoose && !context.canSettle && context.reason && <p className="admin-muted">{context.reason}</p>}
 </section>;
}

function ReceivingForm({preference, busy, stale, fieldErrors, onBack, onReload, onSubmit}) {
 const [method, setMethod] = useState(preference.paymentMethod || '');
 const [bank, setBank] = useState(() => Object.fromEntries(bankFields.map(({key}) => [key, preference[key] || ''])));
 const transfer = method === 'TRANSFER';

 return <form className="admin-card admin-form" onSubmit={event => {
  event.preventDefault();
  if (!stale) onSubmit({paymentMethod: method, ...(transfer ? bank : {})});
 }}>
  <h2>Thông tin nhận tiền</h2>
  <div className="admin-field-grid">
   <label className="admin-field screen-field-wide">Hình thức nhận tiền *
    <select value={method} required disabled={busy} onChange={event => setMethod(event.target.value)}>
     <option value="">Chọn hình thức nhận tiền</option>
     <option value="TRANSFER">{refundMethodNames.TRANSFER}</option>
     <option value="CASH">{refundMethodNames.CASH}</option>
    </select>
    {fieldErrors.paymentMethod && <small className="field-error">{fieldErrors.paymentMethod}</small>}
   </label>
   {transfer && bankFields.map(({key, label, ...limits}) => <label key={key} className="admin-field">{label} *
    <input type="text" required disabled={busy} value={bank[key]} aria-invalid={Boolean(fieldErrors[key])}
     aria-describedby={fieldErrors[key] ? key + '-error' : undefined} {...limits}
     onChange={event => setBank(current => ({...current, [key]: event.target.value}))}/>
    {fieldErrors[key] && <small className="field-error" id={key + '-error'}>{fieldErrors[key]}</small>}
   </label>)}
   {method === 'CASH' && <p className="admin-muted screen-field-wide">Mang theo giấy tờ tùy thân khi đến trung tâm nhận tiền.</p>}
  </div>
  {stale ? <button className="admin-secondary" type="button" onClick={onReload}>Tải lại thông tin</button>
   : <AdminFormFooter busy={busy} onBack={onBack} label={preference.paymentMethod ? 'Cập nhật thông tin' : 'Gửi kế toán'}/>}
 </form>;
}
