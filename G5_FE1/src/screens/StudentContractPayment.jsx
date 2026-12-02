import {useEffect,useRef,useState} from 'react';
import {Check,ChevronDown,Copy,Download,RefreshCw,Upload} from 'lucide-react';
import QRCode from 'qrcode';
import {api} from '../api';
import {AdminLoading,AdminMessage,formatTime} from '../admin/AdminUI';
import {display} from './definitions';
import {useUnsavedChanges} from './ScreenForm';
import {hasPendingPayment,outstandingPayment,paymentAmount,paymentApi,paymentKinds,paymentToday,studentPaymentPayload,submissionStatuses,validateStudentPayment} from './studentPayments';
import './student-payments.css';

function TransferForm({contractId,guide,option,user,onSaved,onLogout,onBusy}){
 const [values,setValues]=useState(()=>({payerName:user.fullName||'',paidOn:'',note:''}));
 const [file,setFile]=useState(null),[uploaded,setUploaded]=useState(null),[busy,setBusy]=useState(false),[error,setError]=useState(''),[errors,setErrors]=useState({}),[copyNotice,setCopyNotice]=useState('');
 const [qr,setQr]=useState(null),[qrLoading,setQrLoading]=useState(false),[qrError,setQrError]=useState('');
 const mounted=useRef(false),pending=useRef(false),request=useRef(null),dirty=useUnsavedChanges();
 const {kind,amount,tuitionAmount,depositAmount,transferMemo,qrPayload,incidentId}=option;
 const {contract,bank}=guide;
 const compensation=kind==='COMPENSATION';
 const waiting=Boolean(kind)&&hasPendingPayment(guide.submissions,kind,incidentId);
 const canSubmit=guide.canSubmit&&Boolean(kind&&transferMemo)&&paymentAmount(amount)!==null&&!waiting;
 useEffect(()=>{mounted.current=true;return()=>{mounted.current=false;request.current?.abort();};},[]);
 useEffect(()=>{onBusy?.(busy);return()=>onBusy?.(false);},[busy]);
 useEffect(()=>{
  setQr(null);setQrError('');setQrLoading(false);
  if(!canSubmit)return;
  const controller=new AbortController();
  setQrLoading(true);
  async function generateQR(){
   try{
    const query=new URLSearchParams({kind,amount});
    if(incidentId)query.set('incidentId',incidentId);
    const payload=qrPayload||(await api(paymentApi+'/contracts/'+encodeURIComponent(contractId)+'/qr?'+query,{signal:controller.signal})).qrPayload;
    const url=await QRCode.toDataURL(payload,{width:264,margin:2,errorCorrectionLevel:'M'});
    if(!controller.signal.aborted)setQr(url);
   }catch(cause){if(!controller.signal.aborted){if(cause.status===401)onLogout?.();else setQrError(cause.message||'Chưa tạo được mã QR. Bạn vẫn có thể dùng số tài khoản và nội dung bên cạnh để chuyển khoản.');}}
   finally{if(!controller.signal.aborted)setQrLoading(false);}
  }
  generateQR();
  return()=>controller.abort();
 },[amount,canSubmit,contractId,incidentId,kind,onLogout,qrPayload]);
 function change(key,value){dirty.current=true;setErrors(current=>({...current,[key]:undefined}));setValues(current=>({...current,[key]:value}));}
 async function copy(value,label){try{await navigator.clipboard.writeText(String(value));setCopyNotice('Đã sao chép '+label+'.');}catch{setCopyNotice('Bạn có thể chọn nội dung trong ô và sao chép thủ công.');}}
 async function submit(event){
  event.preventDefault();if(pending.current||!canSubmit)return;
  const invalid=validateStudentPayment(values,option,file,{submissions:guide.submissions});
  setErrors(invalid);setError('');if(Object.keys(invalid).length){setError('Kiểm tra các thông tin cần bổ sung trước khi gửi bill.');return;}
  pending.current=true;setBusy(true);const controller=new AbortController();request.current=controller;
  try{
   let receipt=uploaded;
   if(!receipt){const form=new FormData();form.append('file',file);form.append('screen','TuitionDetail_Student');receipt=await api('/api/workspace/files',{method:'POST',body:form,signal:controller.signal});if(mounted.current&&!controller.signal.aborted)setUploaded(receipt);}
   const result=await api(paymentApi+'/contracts/'+encodeURIComponent(contractId)+'/submissions',{method:'POST',body:JSON.stringify(studentPaymentPayload(values,option,receipt.id)),signal:controller.signal});
   if(mounted.current&&!controller.signal.aborted){dirty.current=false;onSaved(result);}
  }catch(cause){if(mounted.current&&!controller.signal.aborted){if(cause.status===401)onLogout?.();else{setError(cause.message);setErrors(cause.fields||{});}}}
  finally{pending.current=false;if(mounted.current&&!controller.signal.aborted)setBusy(false);}
 }
 const fieldError=key=>errors[key]&&<small className="field-error">{errors[key]}</small>;
 return <form className="student-payment-form" onSubmit={submit} aria-busy={busy}>
  <div className="student-payment-bank-grid"><section className="student-payment-bank">
   <div className="payment-transfer-total" aria-live="polite"><span>{compensation?'Tiền bồi thường phải nộp':'Học phí và tiền cọc còn phải nộp'}</span><strong>{display(amount,'amount')}</strong></div>
   {!compensation&&<details className="payment-transfer-breakdown">
    <summary>Chi tiết các khoản phải nộp <ChevronDown size={16} aria-hidden="true"/></summary>
    <ul>
     <li><div><strong>Học phí</strong><small>Đã xác nhận {display(contract.tuitionPaid,'amount')} / {display(contract.tuitionDue,'amount')}</small></div><strong>{display(tuitionAmount,'amount')}</strong></li>
     {Number(contract.depositDue)>0&&<li><div><strong>Tiền cọc theo hợp đồng</strong><small>Đã xác nhận {display(contract.depositPaid,'amount')} / {display(contract.depositDue,'amount')}</small></div><strong>{display(depositAmount,'amount')}</strong></li>}
    </ul>
   </details>}
   {['kind','amount','tuitionAmount','depositAmount','incidentId'].filter(key=>errors[key]).map(key=><div key={key}>{fieldError(key)}</div>)}
   {canSubmit&&<><h3>Thông tin nhận chuyển khoản</h3>
    <dl><div><dt>Ngân hàng</dt><dd>{bank.bankName}</dd></div><div><dt>Chủ tài khoản</dt><dd>{bank.accountHolder}</dd></div></dl>
    <label className="admin-field">Số tài khoản<div className="payment-copy-field"><input value={bank.accountNumber||''} readOnly onFocus={event=>event.target.select()} aria-label="Số tài khoản nhận tiền"/><button type="button" className="admin-secondary" onClick={()=>copy(bank.accountNumber,'số tài khoản')} aria-label="Sao chép số tài khoản"><Copy size={15}/></button></div></label>
    <label className="admin-field">Nội dung chuyển khoản bắt buộc<div className="payment-copy-field"><input value={transferMemo} readOnly onFocus={event=>event.target.select()} aria-label="Nội dung chuyển khoản bắt buộc"/><button type="button" className="admin-secondary" onClick={()=>copy(transferMemo,'nội dung chuyển khoản')} aria-label="Sao chép nội dung chuyển khoản"><Copy size={15}/></button></div><small>{compensation?'Sao chép đúng nội dung dành riêng cho khoản bồi thường này.':'Họ tên không dấu và mã học viên. Tên dài được rút gọn; vui lòng sao chép đúng nội dung hệ thống hiển thị.'}</small>{fieldError('transferMemo')}</label>
    {copyNotice&&<p className="payment-copy-notice" role="status">{copyNotice}</p>}
   </>}
  </section>{canSubmit&&<aside className="student-payment-qr" aria-label="Mã QR chuyển khoản"><h3>QR chuyển khoản</h3>{qrLoading?<p role="status">Đang tạo mã QR…</p>:qr?<><img src={qr} alt={compensation?'QR chuyển khoản bồi thường thiết bị':'QR chuyển khoản cho hợp đồng '+contract.code}/><strong>{display(amount,'amount')}</strong><span>{transferMemo}</span><a className="screen-file-link" href={qr} download={'qr-'+contract.code+'-'+kind.toLowerCase()+(incidentId?'-'+incidentId:'')+'.png'}><Download size={14}/>Tải mã QR</a></>:null}{qrError&&<p className="field-error" role="alert">{qrError}</p>}</aside>}</div>
  {waiting?<p className="student-payment-waiting" role="status">Đang có bill chờ kế toán đối chiếu. Vui lòng chờ kết quả trước khi chuyển khoản tiếp.</p>:amount===0?<p className="admin-message"><Check size={15}/>Hợp đồng đã đủ học phí và tiền cọc.</p>:!canSubmit?<p className="admin-message">Hợp đồng hiện chưa cho phép gửi bill mới. Bạn vẫn có thể xem lịch sử và liên hệ trung tâm để được hỗ trợ.</p>:null}
  {canSubmit&&<section className="student-payment-upload"><h3>Đã chuyển khoản? Gửi bill cho kế toán</h3><p className="admin-muted">Tải bill PDF, PNG hoặc JPEG tối đa 2 MB. Số tiền chỉ được ghi nhận sau khi kế toán đối chiếu sao kê.</p><AdminMessage error={error}/><fieldset disabled={busy}><div className="admin-field-grid">
   <label className="admin-field">Tên người chuyển khoản *<input value={values.payerName} onChange={event=>change('payerName',event.target.value)} maxLength={160} required autoComplete="name" aria-invalid={Boolean(errors.payerName)}/>{fieldError('payerName')}</label>
   <label className="admin-field">Ngày chuyển khoản *<input type="date" value={values.paidOn} onChange={event=>change('paidOn',event.target.value)} max={paymentToday()} required aria-invalid={Boolean(errors.paidOn)}/>{fieldError('paidOn')}</label>
   <label className="admin-field screen-field-wide">Bill chuyển khoản *<input type="file" accept="application/pdf,image/png,image/jpeg,.pdf,.png,.jpg,.jpeg" required onChange={event=>{dirty.current=true;setFile(event.target.files?.[0]||null);setUploaded(null);setErrors(current=>({...current,receiptFileId:undefined}));}} aria-invalid={Boolean(errors.receiptFileId||errors.evidence)}/>{file&&<small>{file.name}</small>}{fieldError('receiptFileId')}{fieldError('evidence')}</label>
   <label className="admin-field screen-field-wide">Ghi chú (nếu có)<textarea rows={2} value={values.note} onChange={event=>change('note',event.target.value)} maxLength={1000}/>{fieldError('note')}</label>
  </div></fieldset><button type="submit" disabled={busy||!file||!values.paidOn}><Upload size={15}/>{busy?'Đang gửi bill…':'Gửi bill để kế toán đối chiếu'}</button></section>}
 </form>;
}

const compensationStatuses={
 UNPAID:'Chờ nộp tiền',
 PENDING:'Chờ kế toán đối chiếu',
 CONFIRMED:'Đã xác nhận nhận tiền',
};

function CompensationPayments({guide,contractId,user,onSaved,onLogout,onBusy,busy,selectedId,onSelect}){
 const options=guide.compensationOptions||[];
 if(!options.length)return null;
 return <section className="student-compensation" aria-label="Bồi thường thiết bị">
  <h3>Bồi thường thiết bị</h3>
  <p>IT xử lý cấp thiết bị mới sau khi kế toán xác nhận đã nhận đủ tiền bồi thường.</p>
  <ul className="student-compensation-list">{options.map(option=>{
   const {incidentId,assetCode,description,status}=option;
   const payable=status==='UNPAID'&&guide.canSubmit&&paymentAmount(option.remaining)!==null;
   const expanded=payable&&incidentId===selectedId;
   const lastBill=guide.submissions?.find(item=>item.kind==='COMPENSATION'&&item.incidentId===incidentId);
   return <li key={incidentId}>
    <div className="student-compensation-summary">
     <div><strong>{assetCode?'Thiết bị '+assetCode:option.label||paymentKinds.COMPENSATION}</strong>{description&&<p>{description}</p>}</div>
     <strong>{display(option.amount??option.remaining,'amount')}</strong>
     <span className={'admin-badge'+(status==='CONFIRMED'?'':' is-warning')}>{compensationStatuses[status]}</span>
     {payable&&<button type="button" className="admin-secondary" aria-expanded={expanded} disabled={busy} onClick={()=>onSelect(expanded?null:incidentId)}>
      {expanded?'Đóng thông tin chuyển khoản':'Nộp tiền bồi thường'}
     </button>}
    </div>
    {status==='PENDING'&&<p className="admin-muted">Bill đã được gửi. Vui lòng chờ kết quả đối chiếu.</p>}
    {status==='UNPAID'&&lastBill?.status==='MISMATCH'&&<p className="field-error">{lastBill.reviewNote||'Bill có sai lệch. Kiểm tra thông tin và gửi bill mới.'}</p>}
    {expanded&&<TransferForm key={incidentId} contractId={contractId} guide={guide} option={{...option,amount:Number(option.remaining)}}
     user={user} onSaved={onSaved} onLogout={onLogout} onBusy={onBusy}/>}
   </li>;
  })}</ul>
 </section>;
}

export default function StudentContractPayment({contractId,user,onLogout,onUpdated}){
 const [data,setData]=useState(null),[loading,setLoading]=useState(true),[error,setError]=useState(''),[notice,setNotice]=useState(''),[revision,setRevision]=useState(0);
 const [busy,setBusy]=useState(false),[selectedIncidentId,setSelectedIncidentId]=useState(null);
 useEffect(()=>{const controller=new AbortController();setLoading(true);setError('');api(paymentApi+'/contracts/'+encodeURIComponent(contractId),{signal:controller.signal}).then(result=>{if(!controller.signal.aborted)setData(result);}).catch(cause=>{if(!controller.signal.aborted){if(cause.status===401)onLogout?.();else setError(cause.message);}}).finally(()=>{if(!controller.signal.aborted)setLoading(false);});return()=>controller.abort();},[contractId,revision]);
 function refresh(){if(busy||!window.dispatchEvent(new Event('erhms-before-navigate',{cancelable:true})))return;if(onUpdated)onUpdated();else setRevision(value=>value+1);}
 function saved(result){const message=result.notice||'Đã gửi bill. Vui lòng chờ kế toán đối chiếu sao kê.';if(onUpdated)onUpdated(message);else{setNotice(message);setRevision(value=>value+1);}}
 function selectIncident(incidentId){
  if(!busy&&window.dispatchEvent(new Event('erhms-before-navigate',{cancelable:true})))setSelectedIncidentId(incidentId);
 }
 const contract=data?.contract;
 const enrolledClass=[contract?.enrolledClassCode,contract?.enrolledClassName].filter(Boolean).join(' · ');
 const compensationById=new Map((data?.compensationOptions||[]).map(item=>[item.incidentId,item]));
 const selectedCompensation=compensationById.get(selectedIncidentId);
 const payingCompensation=selectedCompensation?.status==='UNPAID'&&data.canSubmit&&paymentAmount(selectedCompensation.remaining)!==null;
 return <section className="admin-card student-payment-panel" aria-label="Nộp tiền theo hợp đồng"><header className="student-payment-heading"><div><h2>Nộp tiền theo hợp đồng</h2><p>Chuyển khoản đúng nội dung, gửi bill và theo dõi kết quả xác nhận của kế toán.</p></div><button type="button" className="admin-secondary" onClick={refresh} disabled={loading||busy}><RefreshCw size={15}/>Cập nhật trạng thái</button></header><AdminMessage notice={notice}/>
  {loading?<AdminLoading/>:error?<AdminLoading error={error} onRetry={()=>setRevision(value=>value+1)}/>:contract?<>
   <div className="student-payment-identity"><strong>{contract.studentName}</strong><span>Mã học viên: {contract.studentCode||user.studentCode}</span></div>
   {enrolledClass&&<p className="student-payment-eligibility">Bạn đã được xếp vào lớp <strong>{enrolledClass}</strong>.</p>}
   {!enrolledClass&&Number(contract.tuitionRemaining)===0&&contract.status==='ACTIVE'&&<p className="student-payment-eligibility">Học phí đã được xác nhận đủ. Quản lý học viên sẽ kiểm tra hồ sơ xếp lớp.</p>}
   {!enrolledClass&&Number(contract.tuitionRemaining)>0&&data.canSubmit&&<p className="student-payment-eligibility">{contract.classId?'Hệ thống xếp bạn vào lớp ghi trên hợp đồng khi kế toán xác nhận đủ học phí.':'Quản lý học viên sẽ xếp lớp sau khi kế toán xác nhận đủ học phí.'}</p>}
   <CompensationPayments guide={data} contractId={contractId} user={user} onSaved={saved} onLogout={onLogout} onBusy={setBusy} busy={busy} selectedId={selectedIncidentId} onSelect={selectIncident}/>
   {!payingCompensation&&(data.paymentOptions||[]).length>0&&<TransferForm key={contractId+':'+revision} contractId={contractId} guide={data} option={outstandingPayment(data.paymentOptions)} user={user} onSaved={saved} onLogout={onLogout} onBusy={setBusy}/>}
   <section className="student-payment-history"><h3>Bill đã gửi và kết quả đối chiếu</h3>{data.submissions?.length?<div className="admin-table-scroll"><table className="admin-table"><thead><tr><th>Khoản thu</th><th>Số tiền</th><th>Ngày gửi</th><th>Trạng thái</th><th>Bill và ý kiến kế toán</th></tr></thead><tbody>{data.submissions.map(item=><tr key={item.id}><td>{paymentKinds[item.kind]}{item.kind==='COMBINED'&&<><small>Học phí: {display(item.tuitionAmount,'amount')}</small><small>Tiền cọc: {display(item.depositAmount,'amount')}</small></>}{compensationById.get(item.incidentId)?.assetCode&&<small>Thiết bị {compensationById.get(item.incidentId).assetCode}</small>}</td><td>{display(item.amount,'amount')}</td><td>{formatTime(item.createdAt)}</td><td><span className={'admin-badge'+(item.status==='CONFIRMED'?'':' is-warning')}>{submissionStatuses[item.status]||item.status}</span></td><td>{item.receiptFileId&&<a className="screen-file-link" href={'/api/workspace/files/'+encodeURIComponent(item.receiptFileId)} download>{item.filename||'Tải bill đã gửi'}</a>}{item.reviewNote&&<small>{item.reviewNote}</small>}</td></tr>)}</tbody></table></div>:<p className="admin-muted">Bạn chưa gửi bill chuyển khoản cho hợp đồng này.</p>}</section>
  </>:null}
 </section>;
}
