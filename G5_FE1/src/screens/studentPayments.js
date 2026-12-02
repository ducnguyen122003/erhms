export const paymentKinds={TUITION:'Học phí',DEPOSIT:'Cọc theo hợp đồng',COMBINED:'Học phí và tiền cọc',COMPENSATION:'Bồi thường thiết bị'};
export const submissionStatuses={PENDING:'Chờ kế toán đối chiếu',MISMATCH:'Cần làm rõ',CONFIRMED:'Đã xác nhận nhận tiền'};
export const paymentApi='/api/workspace/student-payments';

export function paymentToday(){const now=new Date();return new Date(now.getTime()-now.getTimezoneOffset()*60000).toISOString().slice(0,10);}
export function paymentAmount(value){const amount=Number(value);return value!==''&&Number.isSafeInteger(amount)&&amount>0?amount:null;}
export function normalizedTransferMemo(value){return String(value||'').trim().replace(/\s+/g,' ').toUpperCase();}
export function validPaymentDate(value,today=paymentToday()){
 if(!/^\d{4}-\d{2}-\d{2}$/.test(value||'')||value>today)return false;
 const parsed=new Date(value+'T00:00:00Z');return !Number.isNaN(parsed.valueOf())&&parsed.toISOString().slice(0,10)===value;
}
export function validatePaymentBill(file){
 if(!file||file.size===0)return 'Chọn bill chuyển khoản có dữ liệu.';
 if(file.size>2*1024*1024)return 'Bill chuyển khoản không được vượt quá 2 MB.';
 if(!['application/pdf','image/png','image/jpeg'].includes(file.type)&&!(!file.type&&/\.(pdf|png|jpe?g)$/i.test(file.name||'')))return 'Bill chỉ nhận PDF, PNG hoặc JPEG.';
 return '';
}
export function hasPendingPayment(submissions,kind,incidentId){
 return (submissions||[]).some(item=>{
  if(item.status!=='PENDING')return false;
  if(kind==='COMPENSATION')return item.kind===kind&&item.incidentId===incidentId;
  return item.kind!=='COMPENSATION'&&(item.kind===kind||item.kind==='COMBINED'||kind==='COMBINED');
 });
}
export function outstandingPayment(options=[]){
 const tuition=options.find(option=>option.kind==='TUITION');
 const deposit=options.find(option=>option.kind==='DEPOSIT');
 const tuitionAmount=Number(tuition?.remaining??0),depositAmount=Number(deposit?.remaining??0);
 const due=[tuition,deposit].filter(option=>Number(option?.remaining)>0);
 const source=due.length===2?options.find(option=>option.kind==='COMBINED'):due[0];
 return {kind:source?.kind||'',amount:tuitionAmount+depositAmount,tuitionAmount,depositAmount,
  transferMemo:source?.transferMemo||tuition?.transferMemo||deposit?.transferMemo||'',qrPayload:source?.qrPayload};
}
export function validateStudentPayment(values,option,file,{today=paymentToday(),submissions=[]}={}){
 const errors={};
 if(!option.kind||paymentAmount(option.amount)===null)errors.amount='Không xác định được số tiền phải nộp. Vui lòng cập nhật trạng thái hợp đồng.';
 if(option.kind==='COMPENSATION'&&!option.incidentId)errors.kind='Chọn khoản bồi thường của thiết bị cần thanh toán.';
 if(!values.payerName?.trim()||values.payerName.trim().length>160)errors.payerName='Nhập tên người chuyển khoản, tối đa 160 ký tự.';
 if(!validPaymentDate(values.paidOn,today))errors.paidOn='Chọn ngày chuyển khoản hợp lệ, không ở tương lai.';
 if(!option.transferMemo)errors.transferMemo='Chưa có nội dung chuyển khoản. Vui lòng cập nhật trạng thái hợp đồng.';
 const billError=validatePaymentBill(file);if(billError)errors.receiptFileId=billError;
 if(hasPendingPayment(submissions,option.kind,option.incidentId))errors.kind='Đang có bill chờ kế toán đối chiếu.';
 if(String(values.note||'').trim().length>1000)errors.note='Ghi chú tối đa 1.000 ký tự.';
 return errors;
}
export function studentPaymentPayload(values,{kind,amount,tuitionAmount,depositAmount,transferMemo,incidentId},receiptFileId){
 return {kind,amount,payerName:values.payerName.trim(),paidOn:values.paidOn,transferMemo,receiptFileId,
  ...(kind==='COMBINED'?{tuitionAmount,depositAmount}:{}),
  ...(kind==='COMPENSATION'?{incidentId}:{}),
  note:String(values.note||'').trim()};
}
export function validatePaymentReview(values,submission,expectedMemo,today=paymentToday()){
 const errors={};
 if(!String(values.bankReference||'').trim()||String(values.bankReference).trim().length>120)errors.bankReference='Nhập mã giao dịch đã đối chiếu, tối đa 120 ký tự.';
 const amount=paymentAmount(values.statementAmount);
 if(amount===null||amount!==Number(submission.amount))errors.statementAmount='Số tiền trên sao kê phải khớp số tiền trên bill.';
 if(normalizedTransferMemo(values.statementMemo)!==normalizedTransferMemo(expectedMemo))errors.statementMemo='Nội dung trên sao kê chưa khớp nội dung chuyển khoản bắt buộc.';
 if(!validPaymentDate(values.statementDate,today))errors.statementDate='Chọn ngày trên sao kê hợp lệ, không ở tương lai.';
 if(!values.identityVerified||!values.amountVerified||!values.referenceVerified)errors.verified='Đánh dấu đầy đủ các mục đối chiếu trước khi xác nhận.';
 if(!String(values.changeNote||'').trim()||String(values.changeNote).trim().length>1000)errors.changeNote='Nhập ý kiến xác nhận, tối đa 1.000 ký tự.';
 return errors;
}
export function paymentReviewPayload(values,version){
 return {version,bankReference:values.bankReference.trim(),statementAmount:Number(values.statementAmount),statementMemo:values.statementMemo.trim(),statementDate:values.statementDate,
  identityVerified:Boolean(values.identityVerified),amountVerified:Boolean(values.amountVerified),referenceVerified:Boolean(values.referenceVerified),changeNote:values.changeNote.trim()};
}
