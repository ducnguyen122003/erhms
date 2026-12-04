import {Check} from 'lucide-react';
import {display} from './definitions';

const moneyFormat=new Intl.NumberFormat('vi-VN',{style:'currency',currency:'VND',maximumFractionDigits:2});
export const displayRefundMoney=value=>value==null?'Chưa cập nhật':moneyFormat.format(value);

export const refundRequestFields=[
 {key:'refundPercent',label:'Tỷ lệ hoàn cọc (%)',type:'number',required:true,min:0,max:100,step:1},
 {key:'reason',label:'Lý do xác định tỷ lệ hoàn cọc',type:'textarea',required:true,maxLength:1000},
];

export function refundRequestValues(contractVersion,review){
 return {
  contractVersion,
  refundPercent:review?.refundPercent??100,
  reason:review?.reason??'',
 };
}

export function refundRequestPayload({contractVersion,refundPercent,reason}){
 return {contractVersion,refundPercent,reason};
}

export function refundSettlementFields(method){
 const transfer=method==='TRANSFER',cash=method==='CASH';
 return [
  {key:'bankReference',label:transfer?'Mã giao dịch chuyển khoản':cash?'Số phiếu chi':'Mã chứng từ quyết toán',type:'text',required:true,maxLength:120},
  {key:'evidence',label:transfer?'Chứng từ chuyển khoản':cash?'Phiếu chi đã ký nhận':'Minh chứng quyết toán',type:'evidence',required:true},
  {key:'recipientVerified',label:transfer?'Đã đối chiếu tên chủ tài khoản, số tài khoản và số tiền chuyển':cash?'Đã đối chiếu danh tính học viên và số tiền đã chi':'Đã đối chiếu và xác nhận số tiền hoàn bằng 0',type:'checkbox',required:true},
 ];
}

export function refundSettlementPayload({version,bankReference,evidence,recipientVerified}){
 return {version,bankReference,evidence,recipientVerified};
}

export function RefundReview({context,review,showStatus=false}){
 return <section className="screen-related">
  <h3>Phiếu đề nghị hoàn cọc của IT</h3>
  {showStatus&&<p className="admin-muted">Cọc đã xác nhận {displayRefundMoney(context.depositAmount)}</p>}
  {review&&<dl className="screen-facts">
   <div><dt>Tỷ lệ hoàn cọc</dt><dd>{review.refundPercent}%</dd></div>
   <div><dt>Số tiền đề nghị hoàn</dt><dd>{displayRefundMoney(review.refundAmount)}</dd></div>
   <div className="screen-field-wide"><dt>Lý do</dt><dd>{review.reason}</dd></div>
   <div><dt>Cập nhật lần cuối</dt><dd>{display(review.updatedAt||review.createdAt,'createdAt')}</dd></div>
  </dl>}
  {showStatus&&<p className="admin-muted">{context.settled?'Kế toán đã quyết toán tiền cọc.':context.reason||(review?'Đã gửi phiếu cho kế toán.':'Chưa có phiếu đề nghị hoàn cọc.')}</p>}
 </section>;
}

export const refundMethodNames={TRANSFER:'Chuyển khoản ngân hàng',CASH:'Tiền mặt tại trung tâm',NONE:'Không phát sinh khoản chi'};
export const refundConfirmationLabel='Xác nhận đã tất toán tiền cọc';

export function DepositSettlementOverview({record,context,review,preference,settlement,onConfirm,busy,children}){
 const paid=Number(context.depositAmount??record.depositPaid??0);
 const refund=settlement?.refundAmount??(context.settled?record.refundPaid:context.refundAmount);
 const deduction=settlement?.deductionAmount??Math.max(0,paid-Number(refund));
 const receiving=preference?.paymentMethod?preference:review?.recipientName?{...review,paymentMethod:'TRANSFER',accountHolder:review.recipientName}:null;
 const method=settlement?.paymentMethod||(Number(refund)>0?receiving?.paymentMethod:'NONE');
 return <section className="admin-card screen-settlement">
  <header className="screen-section-header deposit-settlement-heading">
   <div>
    <h2>{record.studentName||'Quyết toán tiền cọc'}</h2>
    <p className="admin-muted">Hợp đồng {record.code}</p>
   </div>
   {context.settled?<span className="admin-badge">Đã tất toán tiền cọc</span>:onConfirm&&
    <button type="button" onClick={onConfirm} disabled={busy||!context.canSettle}
     aria-describedby={context.canSettle?undefined:'deposit-settlement-reason'}>
     <Check size={15} aria-hidden="true"/>{refundConfirmationLabel}
    </button>}
  </header>
  {!context.settled&&!context.canSettle&&<p id="deposit-settlement-reason" className="admin-message">{context.reason||'Hồ sơ chưa đủ điều kiện quyết toán.'}</p>}
  <div>
   <span>Cọc đã xác nhận<strong>{displayRefundMoney(paid)}</strong></span>
   <span>{context.settled?'Đã khấu trừ':'Dự kiến khấu trừ'}<strong>{displayRefundMoney(deduction)}</strong></span>
   <span>{context.settled?'Đã hoàn':'Dự kiến hoàn'}<strong>{displayRefundMoney(refund)}</strong></span>
  </div>
  {(receiving||settlement)&&<section className="screen-related">
   <h3>Thông tin nhận tiền cọc</h3>
   <dl className="screen-facts">
    <div><dt>Hình thức nhận tiền</dt><dd>{refundMethodNames[method]}</dd></div>
    {context.settled&&settlement&&<div><dt>Người nhận</dt><dd>{settlement.recipient}</dd></div>}
    {context.settled&&method==='TRANSFER'&&<div><dt>Tài khoản đã chuyển</dt><dd>{settlement?.accountDetails}</dd></div>}
    {!context.settled&&method==='TRANSFER'&&<>
     <div><dt>Tên chủ tài khoản</dt><dd>{receiving.accountHolder}</dd></div>
     <div><dt>Ngân hàng</dt><dd>{receiving.bankName}</dd></div>
     <div><dt>Số tài khoản</dt><dd>{receiving.accountNumber}</dd></div>
    </>}
    {preference?.submittedAt&&<div><dt>Học viên cập nhật</dt><dd>{display(preference.submittedAt,'createdAt')}</dd></div>}
   </dl>
  </section>}
  {review&&<RefundReview context={context} review={review}/>}
  {context.canSettle&&method==='TRANSFER'&&<p className="admin-muted">Đối chiếu thông tin nhận tiền và xác nhận sau khi chuyển khoản thành công.</p>}
  {context.canSettle&&method==='CASH'&&<p className="admin-muted">Xác minh học viên và lưu phiếu chi sau khi học viên ký nhận tiền mặt.</p>}
  {children}
 </section>;
}
