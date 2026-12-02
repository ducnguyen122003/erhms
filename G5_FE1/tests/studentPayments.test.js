import test from 'node:test';
import assert from 'node:assert/strict';
import {hasPendingPayment,outstandingPayment,paymentAmount,paymentReviewPayload,studentPaymentPayload,validatePaymentBill,validatePaymentReview,validateStudentPayment,validPaymentDate} from '../src/screens/studentPayments.js';

const tuition={kind:'TUITION',remaining:14200000,transferMemo:'NGUYEN ANH DUC HV000123'};
const deposit={kind:'DEPOSIT',remaining:5000000,transferMemo:tuition.transferMemo};
const combined={kind:'COMBINED',remaining:19200000,transferMemo:tuition.transferMemo,qrPayload:'combined-qr'};
const option=outstandingPayment([tuition]),bill={name:'bill.pdf',type:'application/pdf',size:100};
const values={payerName:' Nguyễn Anh Đức ',paidOn:'2026-11-19',note:''};
test('student bill submission preserves the payment details and omits bank reference fields',()=>{
 assert.deepEqual(validateStudentPayment(values,option,bill,{today:'2026-11-19'}),{});
 const payload=studentPaymentPayload({...values,kind:'DEPOSIT',amount:1,transferMemo:'other memo',declaredBankReference:'old-claim',bankReference:'forged-ledger-ref',status:'CONFIRMED'},option,'receipt-id');
 assert.equal(payload.kind,'TUITION');
 assert.equal(payload.transferMemo,option.transferMemo);assert.equal(payload.amount,14200000);assert.equal(payload.payerName,'Nguyễn Anh Đức');
 assert.equal(Object.hasOwn(payload,'declaredBankReference'),false);assert.equal(Object.hasOwn(payload,'bankReference'),false);assert.equal(payload.status,undefined);
});
test('invalid dates, missing transfer information and repeated pending bills are rejected before upload',()=>{
 const errors=validateStudentPayment({...values,paidOn:'2026-11-20'},{...option,amount:0,transferMemo:''},bill,{today:'2026-11-19',submissions:[{kind:'TUITION',status:'PENDING'}]});
 for(const key of ['amount','paidOn','transferMemo','kind'])assert.ok(errors[key]);
 assert.equal(validPaymentDate('2026-02-30','2026-11-19'),false);assert.equal(validPaymentDate('2024-02-29','2026-11-19'),true);
 for(const amount of ['',0,-1,1.5,Infinity,'NaN',9007199254740992])assert.equal(paymentAmount(amount),null);
 assert.equal(hasPendingPayment([{kind:'DEPOSIT',status:'PENDING'}],'TUITION'),false);
 assert.equal(hasPendingPayment([{kind:'TUITION',status:'MISMATCH'}],'TUITION'),false);
});
test('bill validation accepts permitted evidence formats and enforces a two-megabyte limit',()=>{
 for(const type of ['application/pdf','image/png','image/jpeg'])assert.equal(validatePaymentBill({...bill,type}),'');
 assert.equal(validatePaymentBill({name:'scan.JPG',size:100,type:''}),'');
 for(const file of [null,{...bill,size:0},{...bill,size:2097153},{...bill,type:'text/html'}])assert.ok(validatePaymentBill(file));
});
test('accountant confirmation requires the actual statement identity amount memo date and all checkboxes',()=>{
 const review={bankReference:' BANK-ACTUAL ',statementAmount:'14200000',statementMemo:' nguyen  anh duc hv000123 ',statementDate:'2026-11-19',identityVerified:true,amountVerified:true,referenceVerified:true,changeNote:' Khớp sao kê '};
 assert.deepEqual(validatePaymentReview(review,{amount:14200000},option.transferMemo,'2026-11-19'),{});
 const payload=paymentReviewPayload({...review,status:'CONFIRMED',transactionId:'forged'},3);
 assert.equal(payload.bankReference,'BANK-ACTUAL');assert.equal(payload.version,3);assert.equal(payload.statementAmount,14200000);assert.equal(payload.status,undefined);assert.equal(payload.transactionId,undefined);
 const errors=validatePaymentReview({...review,bankReference:'',statementAmount:'100',statementMemo:'other',referenceVerified:false},{amount:14200000},option.transferMemo,'2026-11-19');
 for(const key of ['bankReference','statementAmount','statementMemo','verified'])assert.ok(errors[key]);
});

test('one transfer covers the entire outstanding balance and preserves the two allocations',()=>{
 const payment=outstandingPayment([tuition,deposit,combined]);
 assert.equal(payment.kind,'COMBINED');assert.equal(payment.amount,19200000);assert.equal(payment.qrPayload,'combined-qr');
 assert.deepEqual(validateStudentPayment(values,payment,bill,{today:'2026-11-19'}),{});
 const payload=studentPaymentPayload(values,payment,'receipt-id');
 assert.equal(payload.amount,19200000);assert.equal(payload.tuitionAmount,14200000);assert.equal(payload.depositAmount,5000000);
});

test('confirmed balances reduce the transfer to the outstanding charge or zero',()=>{
 const tuitionPaid={...tuition,remaining:0},depositPaid={...deposit,remaining:0};
 const onlyDeposit=outstandingPayment([tuitionPaid,deposit]);
 assert.equal(onlyDeposit.kind,'DEPOSIT');assert.equal(onlyDeposit.amount,5000000);
 assert.equal(studentPaymentPayload(values,onlyDeposit,'receipt-id').tuitionAmount,undefined);
 const onlyTuition=outstandingPayment([{...tuition,remaining:4200000},depositPaid]);
 assert.equal(onlyTuition.kind,'TUITION');assert.equal(onlyTuition.amount,4200000);
 const paid=outstandingPayment([tuitionPaid,depositPaid]);
 assert.equal(paid.kind,'');assert.equal(paid.amount,0);assert.equal(paid.qrPayload,undefined);
});

test('combined payments block overlap with pending bills for either charge',()=>{
 const payment=outstandingPayment([tuition,deposit,combined]);
 for(const kind of ['TUITION','DEPOSIT','COMBINED']){
  assert.equal(hasPendingPayment([{kind:'COMBINED',status:'PENDING'}],kind),true);
  assert.equal(hasPendingPayment([{kind,status:'PENDING'}],'COMBINED'),true);
  assert.ok(validateStudentPayment(values,payment,bill,{today:'2026-11-19',submissions:[{kind,status:'PENDING'}]}).kind);
 }
});

test('compensation bills preserve the assessed amount and link to the selected incident',()=>{
 const compensation={kind:'COMPENSATION',incidentId:'incident-1',amount:1500000,transferMemo:'BT 000001'};
 const payload=studentPaymentPayload({...values,incidentId:'other-incident',amount:1},compensation,'receipt-id');
 assert.deepEqual(payload,{kind:'COMPENSATION',incidentId:'incident-1',amount:1500000,transferMemo:'BT 000001',paidOn:values.paidOn,payerName:'Nguyễn Anh Đức',receiptFileId:'receipt-id',note:''});
 assert.ok(validateStudentPayment(values,{...compensation,incidentId:null},bill,{today:'2026-11-19'}).kind);
 assert.equal(outstandingPayment([tuition,deposit,combined,{...compensation,remaining:1500000}]).amount,19200000);
});

test('only a pending bill for the same incident blocks compensation submission',()=>{
 const compensation={kind:'COMPENSATION',incidentId:'incident-1',amount:1500000,transferMemo:'BT 000001'};
 const pendingCompensation={kind:'COMPENSATION',incidentId:'incident-1',status:'PENDING'};
 const otherBills=[{...pendingCompensation,incidentId:'incident-2'},{...pendingCompensation,status:'MISMATCH'},{kind:'COMBINED',status:'PENDING'}];
 assert.deepEqual(validateStudentPayment(values,compensation,bill,{today:'2026-11-19',submissions:otherBills}),{});
 assert.ok(validateStudentPayment(values,compensation,bill,{today:'2026-11-19',submissions:[pendingCompensation]}).kind);
 for(const kind of ['TUITION','DEPOSIT','COMBINED'])assert.equal(hasPendingPayment([pendingCompensation],kind),false);
});
