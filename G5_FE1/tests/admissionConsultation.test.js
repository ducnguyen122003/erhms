import test from 'node:test';
import assert from 'node:assert/strict';
import {forms} from '../src/screens/definitions.js';
import {appointmentClassChoices,canRecordConsultation,consultationFields,consultationPayload,newConsultationValues} from '../src/screens/admissionConsultation.js';
import {weeklyPlanLabel} from '../src/screens/classPlanning.js';

const fields=status=>Object.fromEntries(consultationFields(forms.AdmissionConsultation,{status}).map(field=>[field.key,field]));

test('each consultation prefills the current email and starts with fresh consultation fields',()=>{
 for(const status of ['NEW','NEEDS_COUNSELING','DOCUMENT_APPOINTMENT']){
  const record={id:'admission-id',version:8,status,email:'learner@gmail.com',channel:'PHONE',notes:'Previous notes',appointmentAt:'2026-12-15T01:30:00Z',documentDueOn:'2026-12-20',discontinuationReason:'Previous reason'};
  const first=newConsultationValues(record);
  assert.equal(first.id,record.id);assert.equal(first.version,8);
  assert.equal(first.email,record.email);
  for(const key of ['channel','status','notes','appointmentAt','documentDueOn','discontinuationReason'])assert.equal(first[key],'',key);
  first.notes='Unsaved draft';
  assert.equal(newConsultationValues(record).notes,'');assert.equal(record.notes,'Previous notes');
 }
});

test('the email input is editable and only a new address is submitted',()=>{
 const currentEmail='learner@gmail.com';
 const current=newConsultationValues({email:currentEmail});
 assert.equal(fields('NEW').email.type,'email');
 assert.notEqual(fields('NEW').email.readOnly,true);
 assert.equal(newConsultationValues({email:null}).email,'');
 assert.equal(consultationPayload(current,currentEmail).email,undefined);
 assert.equal(consultationPayload({...current,email:''},currentEmail).email,undefined);
 assert.equal(consultationPayload({...current,email:'updated@gmail.com'},currentEmail).email,'updated@gmail.com');
});

test('legacy managed states retain their automatic stage defensively while consultation access is blocked',()=>{
 for(const status of ['PROFILE_PENDING','CONTRACTED','PROFILE_CREATED']){
  const values=newConsultationValues({id:'admission-id',version:4,status,email:'learner@gmail.com',channel:'EMAIL',notes:'Previous notes',documentDueOn:'2026-12-20'});
  assert.equal(values.status,status);assert.equal(values.version,4);
  assert.equal(values.email,'learner@gmail.com');
  for(const key of ['channel','notes','appointmentAt','documentDueOn','discontinuationReason'])assert.equal(values[key],'');
  assert.equal(fields(status).status.disabled,true);
  assert.equal(canRecordConsultation(status),false);
 }
});

test('booked, discontinued and submitted admissions cannot be used for another consultation',()=>{
 for(const status of ['DOCUMENT_APPOINTMENT','NOT_PROCEEDING','PROFILE_PENDING','CONTRACTED','PROFILE_CREATED'])assert.equal(canRecordConsultation(status),false);
 for(const status of ['NEW','CONTACTED','NEEDS_COUNSELING'])assert.equal(canRecordConsultation(status),true);
});

test('further counselling asks for content and an optional callback without submission or refusal fields',()=>{
 const visible=fields('NEEDS_COUNSELING');
 assert.equal(visible.notes.required,true);assert.equal(visible.appointmentAt.required,undefined);
 assert.equal(visible.documentDueOn,undefined);assert.equal(visible.discontinuationReason,undefined);
 assert.deepEqual(visible.status.source,['NEEDS_COUNSELING','DOCUMENT_APPOINTMENT',{id:'NOT_PROCEEDING',name:'Hủy hồ sơ'}]);
 const value=consultationPayload({status:'NEEDS_COUNSELING',notes:'Cần giải đáp học phí',appointmentAt:'2026-12-15T09:00',documentDueOn:'2026-12-20',discontinuationReason:'Old reason'});
 assert.equal(value.appointmentAt,'2026-12-15T09:00');assert.equal(value.documentDueOn,'');assert.equal(value.discontinuationReason,'');
});

test('document submission asks for a required date and permits saving without consultation content',()=>{
 const visible=fields('DOCUMENT_APPOINTMENT');
 assert.equal(visible.documentDueOn.type,'date');assert.equal(visible.documentDueOn.required,true);assert.equal(visible.notes.required,false);
 assert.equal(visible.appointmentAt,undefined);assert.equal(visible.discontinuationReason,undefined);
 const value=consultationPayload({status:'DOCUMENT_APPOINTMENT',documentDueOn:'2026-12-20',appointmentAt:'2026-12-15T09:00',discontinuationReason:'Old reason'});
 assert.equal(value.documentDueOn,'2026-12-20');assert.equal(value.notes,'');assert.equal(value.appointmentAt,'');assert.equal(value.discontinuationReason,'');
});

test('discontinuation asks for a separate reason and removes earlier appointments and counselling content from submission',()=>{
 const visible=fields('NOT_PROCEEDING');assert.equal(visible.discontinuationReason.required,true);
 assert.deepEqual(Object.keys(visible),['channel','status','discontinuationReason']);
 assert.notEqual(visible.status.disabled,true);
 const value=consultationPayload({status:'NOT_PROCEEDING',discontinuationReason:'Không còn nhu cầu',notes:'Old notes',documentDueOn:'2026-12-20',appointmentAt:'2026-12-15T09:00',email:'draft@gmail.com',enrollmentCourse:'Khóa dự kiến'});
 assert.equal(value.discontinuationReason,'Không còn nhu cầu');assert.equal(value.notes,'');assert.equal(value.appointmentAt,'');assert.equal(value.documentDueOn,'');
 assert.equal(value.email,undefined);assert.equal(value.enrollmentCourse,undefined);
});

test('the selected course is prefilled and only a changed course is saved with the consultation',()=>{
 const course='Sửa chữa máy tính Laptop chuyên nghiệp';
 const current=newConsultationValues({enrollmentCourse:course});
 assert.equal(current.enrollmentCourse,course);
 assert.equal(fields('DOCUMENT_APPOINTMENT').enrollmentCourse.source,'enrollmentCourses');
 assert.equal(consultationPayload(current,undefined,course).enrollmentCourse,undefined);
 assert.equal(consultationPayload({...current,status:'DOCUMENT_APPOINTMENT',enrollmentCourse:'Khóa mới'},undefined,course).enrollmentCourse,'Khóa mới');
});

test('course and matching class options are shown only when booking a document appointment',()=>{
 const enrollmentCourse='Laptop';
 const laptopClass={id:'laptop',courseName:enrollmentCourse,weekdays:[1,3,5],startTime:'08:00',endTime:'11:00'};
 const classes=[laptopClass,{id:'pc',courseName:'PC'}];
 for(const status of ['', 'NEEDS_COUNSELING','NOT_PROCEEDING']){
  assert.equal(fields(status).enrollmentCourse,undefined);
  assert.equal(fields(status).preferredClassId,undefined);
  assert.deepEqual(appointmentClassChoices({status,enrollmentCourse},classes),[]);
  assert.equal(consultationPayload({status,enrollmentCourse,preferredClassId:'laptop'}).preferredClassId,undefined);
 }
 const booking={status:'DOCUMENT_APPOINTMENT',enrollmentCourse,preferredClassId:'laptop'};
 assert.deepEqual(appointmentClassChoices(booking,classes),[laptopClass]);
 assert.equal(weeklyPlanLabel(laptopClass),'Thứ Hai, Thứ Tư, Thứ Sáu · 08:00 – 11:00');
 assert.equal(consultationPayload(booking).preferredClassId,'laptop');
});

test('legacy automatic form values cannot change stage and do not grant consultation access',()=>{
 for(const status of ['PROFILE_PENDING','CONTRACTED','PROFILE_CREATED']){
  const visible=fields(status);assert.equal(visible.status.disabled,true);assert.deepEqual(visible.status.source,[status]);assert.equal(visible.notes.required,true);
  assert.equal(canRecordConsultation(status),false);
  assert.equal(visible.documentDueOn,undefined);assert.equal(visible.discontinuationReason,undefined);
  const value={status,notes:'Bổ sung nội dung tư vấn',documentDueOn:'2026-12-20'};assert.deepEqual(consultationPayload(value),value);
 }
});
