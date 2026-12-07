export const consultationOutcomes=['NEEDS_COUNSELING','DOCUMENT_APPOINTMENT',{id:'NOT_PROCEEDING',name:'Hủy hồ sơ'}];
export const managedAdmissionStates=['PROFILE_PENDING','PROFILE_CREATED','CONTRACTED'];
const appointmentFields=['documentDueOn','enrollmentCourse','preferredClassId'];

export function canRecordConsultation(status){return !['NOT_PROCEEDING','DOCUMENT_APPOINTMENT',...managedAdmissionStates].includes(status);}

export function newConsultationValues(record={}){
 return {
  id:record.id,version:record.version??0,
  email:record.email??'',enrollmentCourse:record.enrollmentCourse??'',preferredClassId:record.preferredClassId??'',channel:'',status:managedAdmissionStates.includes(record.status)?record.status:'',
  notes:'',appointmentAt:'',documentDueOn:'',discontinuationReason:''
 };
}

export function consultationFields(fields,values){
 const status=values.status,managed=managedAdmissionStates.includes(status);
 return fields.filter(field=>{
  if(status==='NOT_PROCEEDING')return ['channel','status','discontinuationReason'].includes(field.key);
  if(field.key==='appointmentAt')return status==='NEEDS_COUNSELING';
  if(appointmentFields.includes(field.key))return status==='DOCUMENT_APPOINTMENT';
  if(field.key==='discontinuationReason')return false;
  return true;
 }).map(field=>{
  if(field.key==='status')return {...field,source:managed?[status]:consultationOutcomes,disabled:managed};
  if(field.key==='notes')return {...field,label:status==='DOCUMENT_APPOINTMENT'?'Ghi chú':'Nội dung tư vấn',required:status==='NEEDS_COUNSELING'||managed};
  return field;
 });
}

export function appointmentClassChoices(values,classes=[]){
 return values.status==='DOCUMENT_APPOINTMENT'&&values.enrollmentCourse?classes.filter(row=>row.courseName===values.enrollmentCourse):[];
}

export function consultationPayload(values,currentEmail,currentCourse){
 const payload={...values};
 const email=payload.email?.trim();
 if(!email||email.toLowerCase()===currentEmail?.trim().toLowerCase())delete payload.email;
 if(values.status!=='DOCUMENT_APPOINTMENT'||!payload.enrollmentCourse||payload.enrollmentCourse===currentCourse)delete payload.enrollmentCourse;
 if(values.status!=='DOCUMENT_APPOINTMENT')delete payload.preferredClassId;
 if(values.status==='NOT_PROCEEDING'){
  delete payload.email;
 }
 if(managedAdmissionStates.includes(values.status))return payload;
 return {...payload,
  appointmentAt:values.status==='NEEDS_COUNSELING'?values.appointmentAt||'':'',
  documentDueOn:values.status==='DOCUMENT_APPOINTMENT'?values.documentDueOn||'':'',
  discontinuationReason:values.status==='NOT_PROCEEDING'?values.discontinuationReason||'':'',
  notes:values.status==='NOT_PROCEEDING'?'':values.notes||''
 };
}
