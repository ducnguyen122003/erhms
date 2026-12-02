export const incidentRequestLabels = {
 LOST_REPLACEMENT:'Báo mất thiết bị',
 DAMAGED_EXCHANGE:'Báo hư hỏng thiết bị',
};
export const replacementTypes = Object.keys(incidentRequestLabels);
export const lostEquipmentDamagePercent = 100;
export const equipmentRequestDisplayStatus = request => request.damageAssessmentPending ? 'DAMAGE_ASSESSMENT_PENDING'
 : request.compensationPaymentPending ? 'COMPENSATION_PAYMENT_PENDING' : request.status;

export function changeEquipmentRequest(values, key, value, loans = []) {
 const next = {...values, [key]: value};
 if (key === 'classId') next.studentId = '';
 const changingReportType = key === 'requestType' && replacementTypes.includes(values.requestType) && replacementTypes.includes(value);
 if (['classId', 'studentId', 'requestType'].includes(key) && !changingReportType) {
  if (values.previousLoanId || replacementTypes.includes(next.requestType)) next.equipmentGroupId = '';
  next.previousLoanId = '';
 }
 if (key === 'requestType' && (!values.title?.trim() || values.title === incidentRequestLabels[values.requestType])) {
  next.title = incidentRequestLabels[value] || '';
 }
 if (key === 'previousLoanId') next.equipmentGroupId = loans.find(loan => String(loan.id) === value)?.equipmentGroupId || '';
 if (next.requestType === 'INITIAL' || replacementTypes.includes(next.requestType)) next.quantity = 1;
 return next;
}

const damagePercentOptions = Array.from({length:11},(_,index)=>({id:String(index*10),name:`${index*10}%`}));

export function damageFields(lost, percent) {
 if (lost) return [
  {key:'oldEquipmentConfirmed',type:'checkbox',required:true,label:'Đã đối chiếu việc mất thiết bị cũ'},
  {key:'damageNote',label:'Nội dung xác nhận mất thiết bị',type:'textarea',maxLength:2000,required:true},
 ];
 const fields = [{key:'damagePercent', label:'Mức độ thiệt hại', type:'select', source:damagePercentOptions, required:true}];
 if (percent === '') return fields;
 if (Number(percent) > 0) fields.push({key:'oldEquipmentConfirmed', type:'checkbox', required:true,
  label:'Đã nhận và kiểm tra đúng thiết bị hỏng'});
 fields.push({key:'damageNote', label:Number(percent)===0?'Lý do từ chối cấp thiết bị mới':'Kết quả kiểm tra và xác nhận thiệt hại',
  type:'textarea', maxLength:Number(percent)===0?900:2000, required:true});
 if (Number(percent)>0) fields.push({key:'damageEvidence',label:'Biên bản hoặc minh chứng thiệt hại',type:'evidence',required:true});
 return fields;
}

export const compensationMailLabels = {
 PENDING:'Chờ gửi email',
 SENT:'Đã gửi email',
 FAILED:'Chưa gửi được, hệ thống sẽ thử lại',
};
