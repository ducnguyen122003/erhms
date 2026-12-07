import {useEffect,useRef,useState} from 'react';
import {ArrowLeft,ArrowUpRight,CalendarDays,Check,Download,Plus,RefreshCw,ScanFace,Search,ShieldCheck,TriangleAlert} from 'lucide-react';
import {api} from '../api';
import {dashboardRoles} from '../roles';
import {AdminDialog,AdminLoading,AdminMessage,AdminPage,AdminPagination,AdminStats} from '../admin/AdminUI';
import {admissionPath,canScreen,classLearnerPath,equipmentRecoveryTitle,equipmentRequestFolderPath,fromAdmissionAccounts,hasEquipmentRecoveryTabs,otherEquipmentPath,screenPath,screens,screenTitle} from './access';
import {EquipmentRecoveryNavigation} from './EquipmentRequestNavigation';
import {actionForms,columns,defaults,display,filterStates,forms,formBacks,incidentRecoveryFields,labels,statuses,targets} from './definitions';
import ScreenForm,{Evidence,Fields,localDateTime,optionLabel,prepareValues,useUnsavedChanges} from './ScreenForm';
import './screens.css';
import './calendar.css';
import TimetableConflictNotice from './TimetableConflictNotice';
import CheckInCodeCard from './face/CheckInCodeCard';
import AdmissionDocumentUpload from './AdmissionDocumentUpload';
import ProfileDocuments from './ProfileDocuments';
import {admissionStatus} from './admissionDocuments';
import {admissionTab} from './admissionDashboard';
import {canRecordConsultation} from './admissionConsultation';
import ClassSchedule from './ClassSchedule';
import ClassRoster from './ClassRoster';
import Gradebook from './Gradebook';
import {StudentProfileHeader,StudentProfileSections} from './StudentProfile';
import {equipmentRequestDisplayStatus,replacementTypes} from './equipmentReplacement';
import EquipmentHandoverDownload from './EquipmentHandoverDownload';
import {attendanceDetailSearch,attendanceReturnSearch} from './attendanceSchedule';
import ClosureConditions from './ClosureConditions';

const empty={},newForms=new Set(['AddCourse','AddClass','AddAsset','AddEquipmentRequest','SendNotification','TimeTable_EditSession']);
const editableClass=classroom=>!['COMPLETED','CANCELLED'].includes(classroom.status);
function weekRange(value=new Date()){const monday=new Date(value);monday.setHours(12,0,0,0);monday.setDate(monday.getDate()-(monday.getDay()+6)%7);const sunday=new Date(monday);sunday.setDate(sunday.getDate()+6);const day=date=>new Date(date.getTime()-date.getTimezoneOffset()*60000).toISOString().slice(0,10);return {from:day(monday),to:day(sunday)};}
const sectionNames={history:'Lịch sử xử lý',enrollments:'Lớp học đang tham gia',classes:'Các lớp học',students:'Danh sách học viên',sessions:'Lịch học',loans:'Biên bản thiết bị',maintenance:'Phiếu bảo trì',incidents:'Sự cố liên quan',assessments:'Cấu hình đầu điểm',lecturers:'Giảng viên đủ điều kiện',};
const requestStatusLabels={NEW:'Chờ tiếp nhận',PREPARING:'Đã tiếp nhận'};
const statusLabel=(value,resource)=>(resource==='requests'&&requestStatusLabels[value])||display(value);
function Badge({value,resource}){
 const tone=['REJECTED','LOST_EQUIPMENT'].includes(value)?'is-danger':(['PENDING','NEW','NOT_PROCEEDING','DOCUMENTS_INCOMPLETE','MISMATCH','ABSENT','OPEN','RETURN_DUE','WITHDRAWN','FAILED','SENT_FOR_SIGNATURE','SIGNATURE_REVIEW','DAMAGED_EQUIPMENT','DAMAGE_ASSESSMENT_PENDING','COMPENSATION_PAYMENT_PENDING'].includes(value)?'is-warning':'');
 return <span className={['admin-badge',tone].filter(Boolean).join(' ')}>{statusLabel(value,resource)}</span>;
}
function AdmissionBadges({record}){const primary=admissionStatus(record);return <div className="admission-status-badges"><Badge value={primary}/>{record.documentStatus&&primary!==record.documentStatus&&<Badge value={record.documentStatus}/>}</div>;}
function listCell(row,key,resource){
 if(key==='status'&&resource==='admissions')return <AdmissionBadges record={row}/>;
 if(key==='status'&&resource==='requests')return <Badge value={equipmentRequestDisplayStatus(row)} resource={resource}/>;
 if(key==='returnOutcome')return row.returnOutcome?<Badge value={row.returnOutcome}/>:'—';
 if(['status','state','returnStatus'].includes(key))return <Badge value={key==='returnStatus'?row.returnOutcome||row[key]:row[key]} resource={resource}/>;
 return display(row[key],key);
}
function destination(result){const kind=screens[result.screen]?.kind;return screenPath(result.screen,['list','notifications','timetable','report'].includes(kind)?null:result.id);}
function Facts({record,showManager=true,hideStorageLocation=false}){return <dl className="screen-facts">{Object.entries(record).filter(([key,value])=>labels[key]&&value!==null&&value!==undefined&&!['status','state','content','profileEvidence'].includes(key)&&(showManager||key!=='managerName')&&!(hideStorageLocation&&key==='location')).map(([key,value])=><div key={key} className={key==='rejectionReason'?'screen-field-wide':undefined}>
 <dt>{key==='signatureApprovedAt'&&record.signatureMethod==='RETAKE_ACCEPTANCE'?'Ngày xác nhận trực tuyến':labels[key]}</dt>
 <dd>{/Evidence$|^evidence$|^approvalReference$/.test(key)?<Evidence value={value}/>:key==='rejectionReason'?value:display(value,key)}
  {key==='email'&&record.emailHasAccount&&!record.profileStudentId&&<span className="admission-email-warning"><TriangleAlert size={13} aria-hidden="true"/>Email này đã được dùng để tạo tài khoản.</span>}
 </dd>
</div>)}</dl>;}
function RelatedTable({rows,title,onOpen}){if(!rows?.length)return <section className="screen-related"><h3>{title}</h3><p className="admin-muted">Chưa có dữ liệu được ghi nhận.</p></section>;const keys=[...new Set(rows.flatMap(Object.keys))].filter(key=>labels[key]).slice(0,7);return <section className="screen-related"><h3>{title}</h3><div className="admin-table-scroll"><table className="admin-table"><thead><tr>{keys.map(key=><th key={key}>{labels[key]}</th>)}{onOpen&&<th>Thao tác</th>}</tr></thead><tbody>{rows.map((row,index)=><tr key={row.id||index}>{keys.map(key=><td key={key}>{/Evidence$|^evidence$|^approvalReference$/.test(key)?<Evidence value={row[key]}/>:display(row[key],key)}</td>)}{onOpen&&<td><button type="button" className="admin-text-button" onClick={()=>onOpen(row)}>Xem<ArrowUpRight size={13}/></button></td>}</tr>)}</tbody></table></div></section>;}
function ActionEditor({title,action,fields,record,options,code,busy,errors,error,onSave,onClose,children}){
 const [values,setValues]=useState(()=>({...defaults,...record,returnedAt:localDateTime(new Date().toISOString()),assets:[],recipients:[]})),[uploading,setUploading]=useState(false);
 const [reasonError,setReasonError]=useState(''),dirty=useUnsavedChanges();
 const submit=event=>{
  event.preventDefault();
  const clearDirty=()=>{dirty.current=false;};
  if(action==='reject'){
   if(fields[0]?.readOnly){onSave({version:values.version,automaticRejection:true},clearDirty);return;}
   const rejectionReason=values.rejectionReason?.trim();
   if(!rejectionReason){setReasonError('Vui lòng nhập lý do từ chối.');return;}
   onSave({version:values.version,rejectionReason},clearDirty);
   return;
  }
  if(action==='cancel-admission'){
   onSave({version:values.version,status:'NOT_PROCEEDING',channel:values.channel||'PHONE',discontinuationReason:values.discontinuationReason},clearDirty);
   return;
  }
  if(action==='create-student-account'){
   onSave({version:values.version,expectedEmail:values.email},clearDirty);
   return;
  }
  if(action==='confirm-recovery'){
   onSave({version:values.version,assetStatus:values.assetStatus,receivedChecked:values.receivedChecked===true},clearDirty);
   return;
  }
  const payload=action==='update-email'?{version:values.version,email:values.email}:prepareValues(values,fields);
  onSave(payload,clearDirty);
 };
 const submitLabel=({'confirm-recovery':'Xác nhận thu hồi','update-email':'Lưu email','cancel-admission':'Xác nhận hủy hồ sơ','create-student-account':'Tạo tài khoản',reject:'Xác nhận từ chối'}[action]||'Xác nhận');
 return <AdminDialog title={title} onClose={onClose} busy={busy||uploading}><form className="admin-dialog-body screen-action-form" onSubmit={submit} aria-busy={busy||uploading}><AdminMessage error={error}/>
  {children}
  {fields.length>0&&<fieldset disabled={busy||uploading}><Fields fields={fields} values={values} setValue={(key,value)=>{dirty.current=true;if(key==='rejectionReason')setReasonError('');setValues(current=>({...current,[key]:value}));}} options={options} errors={reasonError?{...errors,rejectionReason:reasonError}:errors} code={code} disabled={busy} onUploading={setUploading}/></fieldset>}
  <div className="admin-dialog-actions"><button type="button" className="admin-secondary" onClick={onClose} disabled={busy||uploading} data-initial-focus>{action==='cancel-admission'?'Quay lại':'Hủy'}</button><button type="submit" className={action==='cancel-admission'?'admin-danger':undefined} disabled={busy||uploading}><Check size={14}/>{busy||uploading?'Đang xử lý…':submitLabel}</button></div></form></AdminDialog>;
}

export default function BusinessScreen({code,accountId:id,user,functions=[],onNavigate,onLogout,onChanged,initialNotice='',listNavigation=null,previousHref}){
 const managesClassList=['ListClass','ListClassProgress'].includes(code)&&user.role==='MANAGER';
 const managesClass=code==='ClassDetail'&&user.role==='MANAGER';
 const tracksClass=code==='ClassProgressDetail'&&user.role==='MANAGER';
 const classPlanList=code==='ListClass'||code==='ListClassProgress';
 const spec=screens[code],[data,setData]=useState(null),[loading,setLoading]=useState(true),[error,setError]=useState(''),[notice,setNotice]=useState(initialNotice),[fieldErrors,setFieldErrors]=useState({}),[failureCode,setFailureCode]=useState(''),[revision,setRevision]=useState(0),[saving,setSaving]=useState(false),[action,setAction]=useState(null),[search,setSearch]=useState(''),[filter,setFilter]=useState(()=>({q:search,status:managesClassList?'ACTIVE':'',year:'',page:0,from:'',to:'',...(screens[code].kind==='timetable'?weekRange():{})}));
 const controllerRef=useRef(null),pending=useRef(false),mounted=useRef(false);
 const [gradebookRefreshPending,setGradebookRefreshPending]=useState(false);
 const isReport=spec.kind==='report',record=data?.record,related=data?.related||empty,options=data?.options||empty,can=target=>canScreen(target,user,functions);
 const admissionParams=new URLSearchParams(window.location.search),admissionQueue=admissionTab(admissionParams);
 const admissionAccountsOrigin=fromAdmissionAccounts(admissionParams)&&can('AdmissionStudentAccounts');
 const admissionDocumentsView=code==='ListAdmissionApplicationDetail'&&admissionParams.get('view')==='documents';
 const admissionBooked=record?.status==='DOCUMENT_APPOINTMENT';
 const equipmentInventory=code==='EquipmentRequestDetail_IT'?related.inventory:null;
 const replacementRequest=replacementTypes.includes(record?.requestType);
 const assessmentPending=record?.damageAssessmentPending===true;
 const compensationPending=record?.compensationPaymentPending===true;
 const replacementBlocked=assessmentPending||compensationPending;
 const equipmentContext=new URLSearchParams(window.location.search);
 let equipmentReturnPath=null;
 if(record&&['EquipmentRequestDetail_IT','AssetHandover','AssetHandover_Receipt'].includes(code)&&can('ListEquipmentRequest_IT')){
  const view=equipmentContext.get('equipmentView'),folder=record.classId||'unassigned';
  if(view==='other')equipmentReturnPath=otherEquipmentPath(equipmentContext);
  else if(equipmentContext.get('folder')?.toLowerCase()===folder&&(view==='handover'||record.requestType==='INITIAL'))
   equipmentReturnPath=equipmentRequestFolderPath(folder,equipmentContext);
  else if(code==='AssetHandover_Receipt'||code==='AssetHandover'&&record.requestType==='INITIAL')
   equipmentReturnPath=equipmentRequestFolderPath(record.requestId||code==='AssetHandover'?record.classId:null,
    new URLSearchParams({equipmentView:'handover',equipmentStage:'ALL'}));
  else equipmentReturnPath=record.requestType==='INITIAL'?equipmentRequestFolderPath(folder):otherEquipmentPath();
 }
 const equipmentReturnQuery=equipmentReturnPath?.split('?')[1];
 const handoverAccepted=['PREPARING','READY'].includes(record?.status);
 const handoverComplete=record?.status==='DELIVERED'||related.handover?.remainingQuantity===0;
 const hasHandoverLearner=Boolean(record?.classId&&record?.studentId);
 const handoverUnavailable=code==='AssetHandover'&&(!hasHandoverLearner||!handoverAccepted||replacementBlocked||handoverComplete||!options.assets?.length);
 const handoverMessage=handoverComplete?'Yêu cầu đã được bàn giao đủ thiết bị.'
  :!hasHandoverLearner?'Yêu cầu cần gắn với lớp và học viên trước khi bàn giao.'
  :record?.status==='REJECTED'?'Yêu cầu này đã bị từ chối.'
  :replacementBlocked?'Yêu cầu đang chờ quy trình xử lý mất hoặc hỏng thiết bị.'
  :handoverAccepted?'Chưa có thiết bị khả dụng để bàn giao cho yêu cầu này.':'Hãy tiếp nhận yêu cầu trước khi chuẩn bị bàn giao.';
 const itIncidentList=code==='ListAssetIncident'&&user.role==='IT_SUPPORT';
 const itRecoveryList=code==='ListAssetRecovery'&&user.role==='IT_SUPPORT';
 const recoveryTabs=!id&&(itRecoveryList||itIncidentList)&&hasEquipmentRecoveryTabs(user,functions);
 const showOutcomeFilters=itIncidentList||(itRecoveryList&&!recoveryTabs);
 const listColumns=itIncidentList?['assetCode','studentName','returnOutcome','status']:columns[data?.resource]||[];
 const listStatuses=[...(filterStates[data?.resource]||[]),...(showOutcomeFilters?['LOST_EQUIPMENT','DAMAGED_EQUIPMENT']:[])];
 const isEquipmentReturn=['ListAssetDetail','Recovery_Withdrawal'].includes(code);
 useEffect(()=>{mounted.current=true;return()=>{mounted.current=false;controllerRef.current?.abort();};},[]);
 useEffect(()=>{const timer=setTimeout(()=>setFilter(current=>current.q===search?current:{...current,q:search,page:0}),300);return()=>clearTimeout(timer);},[search]);
 useEffect(()=>{const controller=new AbortController();setLoading(true);setError('');const params=new URLSearchParams(filter);api('/api/workspace/screens/'+code+(id?'/'+id:'')+'?'+params,{signal:controller.signal}).then(result=>{
  if(controller.signal.aborted)return;
  setData(result);
  if(code==='ClassGradebook')setGradebookRefreshPending(false);
 }).catch(cause=>{if(!controller.signal.aborted){if(cause.status===401)onLogout();else setError(cause.message);}}).finally(()=>{if(!controller.signal.aborted)setLoading(false);});return()=>controller.abort();},[code,id,filter,revision]);
 const go=(target,key)=>onNavigate(screenPath(target,key));
 const facePath=studentId=>{
  const context=new URLSearchParams({admissionId:id,tab:admissionQueue});
  if(admissionAccountsOrigin)context.set('returnTo','admission-accounts');
  return screenPath('FaceEnrollment',studentId)+'?'+context;
 };
 async function mutate(values,clearDirty,actionName=null,targetId=id){
  if(pending.current)return false;pending.current=true;setSaving(true);setError('');setNotice('');setFieldErrors({});setFailureCode('');const controller=new AbortController();controllerRef.current=controller;
  const endpoint=actionName==='create-student-account'?'/api/workspace/student-accounts/admissions/'+encodeURIComponent(targetId):
   actionName==='cancel-admission'?'/api/workspace/screens/AdmissionConsultation/'+targetId:
   '/api/workspace/screens/'+code+(targetId?'/'+targetId:actionName?'/new':'')+(actionName?'/actions/'+actionName:'');
  try{const response=await api(endpoint,{method:'POST',body:JSON.stringify(values),signal:controller.signal});if(!mounted.current)return false;clearDirty?.();onChanged?.();setAction(null);
   if(actionName==='create-student-account'){
    if(response.accountId&&can('FaceEnrollment'))onNavigate(facePath(response.accountId),{notice:response.notice});
    else{
     setRevision(current=>current+1);
     setNotice(response.notice);
    }
    return true;
   }
   const params=new URLSearchParams(window.location.search);let path=code==='TimeTable_EditSession'&&params.has('returnClassId')&&can('ClassDetail')?screenPath('ClassDetail',values.classId):destination(response);
   if(code==='Attendance_Correction'&&params.get('returnAttendance')==='1')path+='?'+attendanceDetailSearch(params);
   if(code==='AssetHandover'&&response.screen==='AssetHandover_Receipt'){
    if(!can(response.screen))path=equipmentReturnPath||window.location.pathname;
    else if(equipmentReturnQuery)path+='?'+equipmentReturnQuery;
   }
   if(response.screen==='ListAdmissionApplicationDetail'&&data?.resource==='admissions')path=admissionPath(response.screen,admissionQueue,response.id,undefined,admissionAccountsOrigin);
   const currentPath=data?.resource==='admissions'?window.location.pathname+window.location.search:window.location.pathname;
   if(path===currentPath){if(code==='ClassGradebook')setGradebookRefreshPending(true);setRevision(current=>current+1);setNotice(response.notice);}else onNavigate(path,{notice:response.notice});return true;
  }catch(cause){if(!mounted.current||controller.signal.aborted)return false;if(cause.status===401)onLogout();else{setError(cause.message);setFailureCode(cause.code||'');setFieldErrors(cause.fields||{});if(cause.code==='TIMETABLE_CONFLICT')setFieldErrors(current=>({...current,startsAt:cause.message}));}return false;}
  finally{pending.current=false;if(mounted.current&&!controller.signal.aborted)setSaving(false);}
 }
 function openAction(key,title,fields=actionForms[key],override={}){setError('');setFieldErrors({});setAction({key,title,fields,override});}
 const run=(key,payload=empty)=>mutate({version:record?.version,...payload},null,key);
 function targetFor(row){if(code==='TimeTable_Conflict')return 'TimeTable_EditSession';if(code==='ListClassProgress')return 'ClassProgressDetail';if(code==='ListClass_Lecturer')return 'ClassDetail_Lecturer';if(code==='StudentAssets')return 'StudentAssetReceipt';if(code==='AssetHandover_Receipt')return 'AssetHandover_Receipt';if(spec.kind==='timetable'||code==='ClassGradebook')return code;return targets[data?.resource];}
 function openRow(row){const target=targetFor(row);if(target&&can(target))go(target,row.id);}
 function rowActionLabel(row){
  if(code!=='ClassGradebook')return 'Xem chi tiết';
  return data.canWrite&&editableClass(row)?'Nhập điểm':'Xem bảng điểm';
 }
 const genericBack=spec.back||formBacks[code];
 const back=()=>{
  if(code==='AdmissionConsultation'&&can('ListAdmissionApplicationDetail')){onNavigate(admissionPath('ListAdmissionApplicationDetail',admissionQueue,id,undefined,admissionAccountsOrigin));return;}
  if(admissionDocumentsView){onNavigate(admissionPath(code,admissionQueue,id,undefined,admissionAccountsOrigin));return;}
  if(code==='ListAdmissionApplicationDetail'&&admissionAccountsOrigin){go('AdmissionStudentAccounts');return;}
  if(code==='ListAdmissionApplicationDetail'&&can('ListAdmissionApplication')){onNavigate(admissionPath('ListAdmissionApplication',admissionQueue));return;}
  if(equipmentReturnPath){onNavigate(equipmentReturnPath);return;}
  if(code==='ListAssetDetail'&&user.role==='IT_SUPPORT'&&can('AssetIncidentDetail')&&previousHref?.startsWith(screenPath('AssetIncidentDetail')+'/')){
   onNavigate(previousHref);return;
  }
  if(code==='ClassGradebook'&&id){go('ClassGradebook');return;}
  if(code==='Attendance_Correction'&&can('ClassAttendance')){
   const params=new URLSearchParams(window.location.search);
   if(params.get('returnAttendance')==='1'){onNavigate(screenPath('ClassAttendance',id)+'?'+attendanceDetailSearch(params));return;}
  }
  if(code==='ClassAttendance'&&can('ListAttendance')){
   const query=attendanceReturnSearch(new URLSearchParams(window.location.search));
   if(query){onNavigate(screenPath('ListAttendance')+query);return;}
  }
  if(user.role==='ADMIN'&&code==='ClassDetail'&&can('CourseSchedules')){onNavigate(screenPath('CourseSchedules')+(record?.courseId?'?'+new URLSearchParams({courseId:record.courseId,year:record.planYear||''}):''));return;}
  const returnClassId=new URLSearchParams(window.location.search).get('returnClassId');
  if(code==='TimeTable_EditSession'&&/^[0-9a-f-]{36}$/i.test(returnClassId||'')&&can('ClassDetail')){go('ClassDetail',returnClassId);return;}
  if(genericBack&&can(genericBack)){
   const backId=['list','notifications','timetable','report'].includes(screens[genericBack]?.kind)||genericBack==='StudentProfileDetail_Student'?null:genericBack==='AssetHandover'?record?.requestId:id;
   if(genericBack!=='AssetHandover'||backId){go(genericBack,backId);return;}
  }
  const fallback={courses:user.role==='LECTURER'?'ListClass_Lecturer':'ListCourse',classes:user.role==='ADMIN'?'CourseSchedules':user.role==='LECTURER'?'ListClass_Lecturer':'ListClass',requests:user.role==='IT_SUPPORT'?'ListEquipmentRequest_IT':'ListEquipmentRequest',loans:user.role==='STUDENT'?'StudentAssets':'ListAssetRecovery',students:user.role==='STUDENT'?'StudentProfileDetail_Student':'ListStudent',assets:'ListAsset',incidents:'ListAssetIncident',notifications:'ListNotification',closures:'ListTrainingClosure'}[data?.resource];
  if(fallback&&can(fallback))go(fallback);else onNavigate('dashboard');
 };
 const openClassSession=session=>onNavigate(screenPath('TimeTable_EditSession',session?.id)+'?classId='+encodeURIComponent(record.id)+'&returnClassId='+encodeURIComponent(record.id));
 const openRelated=(name)=>{
  if(name==='enrollments'&&code==='StudentProfileDetail'&&can('ClassLearnerDetail'))
   return row=>onNavigate(classLearnerPath(row.classId,record.id));
  const target=name==='sessions'?'ClassAttendance':name==='classes'?(user.role==='LECTURER'?'ClassDetail_Lecturer':'ClassDetail'):name==='loans'||(name==='history'&&data?.resource==='assets')?(user.role==='STUDENT'?'StudentAssetReceipt':'AssetHandover_Receipt'):name==='incidents'?'AssetIncidentDetail':null;
  return target&&can(target)?row=>go(target,row.id):null;
 };
 const actionButtons=[];
 function addButton(key,label,handler,disabled=false){actionButtons.push(<button key={key} type="button" className="admin-secondary" disabled={saving||disabled} onClick={handler}>{label}</button>);}
 if(record){
  if(code==='ListAdmissionApplicationDetail'){
   if(user.role==='HR'&&data.canCreateStudentAccount)actionButtons.push(
    <button key="create-student-account" type="button" disabled={saving} onClick={()=>openAction('create-student-account','Tạo tài khoản học viên',[])}>Tạo tài khoản học viên</button>
   );
   if(user.role==='HR'&&data.canRegisterFace&&record.profileStudentId&&can('FaceEnrollment'))
    addButton('register-face',data.faceRegistered?'Xem khuôn mặt đã đăng ký':'Đăng ký khuôn mặt để điểm danh',()=>onNavigate(facePath(record.profileStudentId)));
   if(data.canEditProfile)addButton('edit-profile-documents','Bổ sung / chỉnh sửa giấy tờ',()=>onNavigate(admissionPath(code,admissionQueue,record.id,'documents',admissionAccountsOrigin)));
   if(admissionBooked){
    if(data.canSubmitProfile)addButton('upload-profile','Tải hồ sơ lên',()=>onNavigate(admissionPath(code,admissionQueue,record.id,'documents')));
    if(data.canSubmitProfile&&can('AdmissionConsultation'))addButton('cancel-admission','Hủy hồ sơ',()=>openAction('cancel-admission','Hủy hồ sơ',[{
     key:'discontinuationReason',label:'Lý do hủy hồ sơ',type:'textarea',required:true,maxLength:2000,
    }],{discontinuationReason:''}));
   }
   else if(data.canConsult&&canRecordConsultation(record.status)&&can('AdmissionConsultation'))addButton('consultation','Ghi nhận tư vấn',()=>onNavigate(admissionPath('AdmissionConsultation',admissionQueue,record.id)));
   else{
    if(data.canEditCourse)addButton('update-course',record.enrollmentCourse?'Đổi khóa học':'Chọn khóa học',()=>openAction('update-course','Khóa học đăng ký',[{key:'enrollmentCourse',label:'Khóa học đăng ký',type:'select',source:'enrollmentCourses',required:true,wide:true}]));
    if(data.canEditEmail)addButton('update-email','Sửa email',()=>openAction('update-email','Sửa email học viên'));
   }
  }
  if(managesClass&&can('ClassProgressDetail'))addButton('ClassProgressDetail','Theo dõi điểm danh & điểm',()=>go('ClassProgressDetail',record.id));
  for(const [label,target] of Array.isArray(spec.actions)?spec.actions:[])if(can(target)){let nextId=record.id;if(target==='AddEquipmentRequest'){addButton(target,label,()=>onNavigate(screenPath(target)+'?classId='+record.id));continue;}
   if(target==='ClassAttendance')continue; // A session is selected from the actual timetable below.
   if(['list','timetable','notifications','report'].includes(screens[target]?.kind))nextId=null;
   if(target==='AssetHandover'){
    if(handoverAccepted&&hasHandoverLearner&&!replacementBlocked)addButton(target,label,()=>onNavigate(screenPath(target,record.id)+(equipmentReturnQuery?'?'+equipmentReturnQuery:'')));
    continue;
   }
   if(target==='EditClass'&&data.resource==='classes'&&['COMPLETED','CANCELLED'].includes(record.status))continue;
   if(target==='ListClass'){addButton(target,label,()=>go(target));continue;}
   addButton(target,label,()=>go(target,nextId));
  }
  if(code==='EquipmentRequestDetail_IT'&&data.canWrite&&record.status==='NEW'){
   const automaticReason=equipmentInventory?.automaticRejectionReason;
   const rejectionFields=automaticReason?actionForms.reject.map(field=>({...field,readOnly:true})):actionForms.reject;
   // An initial request can be accepted on its own here, or together with its class in the request folder.
   if(!replacementBlocked)addButton('prepare','Tiếp nhận yêu cầu',()=>run('prepare'),!equipmentInventory?.canAccept);
   if(record.requestType==='INITIAL'&&can('ListEquipmentRequest_IT'))addButton('request-folder','Mở thư mục tiếp nhận',()=>onNavigate(equipmentRequestFolderPath(record.classId||'unassigned')));
   if(!replacementRequest)addButton('reject','Từ chối yêu cầu',()=>openAction('reject','Từ chối yêu cầu cấp thiết bị',
    rejectionFields,{rejectionReason:automaticReason||''}));
  }
  if(code==='ViewNotification'&&!record.readAt)addButton('read','Đánh dấu đã đọc',()=>run('read'));
  if(code==='ViewNotification'&&record.targetScreen&&can(record.targetScreen))addButton('target','Mở nội dung liên quan',()=>go(record.targetScreen,record.targetId));
  if(isEquipmentReturn&&data.canWrite&&!record.returnedAt)addButton('recover','Kiểm tra & xác nhận trả',()=>openAction('confirm','Ghi nhận thiết bị đã thực nhận',actionForms.recover));
  const incidentOpen=code==='AssetIncidentDetail'&&data.canWrite&&record.status!=='RESOLVED'&&!record.approvalReference&&!record.replacementRequestId;
  // Once the device has been assessed, IT confirms its recovery from the same page.
  if(incidentOpen&&record.loanId&&record.technicalNote)addButton('confirm-recovery','Xác nhận thu hồi thiết bị',()=>openAction('confirm-recovery','Xác nhận thu hồi thiết bị',incidentRecoveryFields(record)));
  if(incidentOpen)addButton('incident',record.technicalNote?'Sửa đánh giá kỹ thuật':'Lưu đánh giá kỹ thuật',()=>openAction('save','Đánh giá kỹ thuật thiết bị',[...(!record.loanId?[{key:'loanId',label:'Biên bản bàn giao liên quan',type:'select',source:'loans'}]:[]),...actionForms.incident]));
  if(code==='AssetIncidentDetail'&&record.loanId&&user.role==='IT_SUPPORT'&&can('ListAssetDetail'))addButton('return-detail','Mở hồ sơ trả thiết bị',()=>go('ListAssetDetail',record.loanId));
 }
 const consultationClosed=data?.resource==='admissions'&&!canRecordConsultation(record?.status);
 const formFields=forms[code];
 const showForm=Boolean(formFields&&(record||newForms.has(code))&&data?.canWrite&&!(code==='AdmissionConsultation'&&consultationClosed));
 const list=data&&!record&&!showForm&&!isReport;
 const editor=showForm&&<ScreenForm
  key={code+':'+id}
  code={code} fields={formFields} record={record||empty} related={related} options={options}
  user={user} onLogout={onLogout} busy={saving} error={action?'':error} errors={fieldErrors} notice={notice}
  onSave={mutate}
  onBack={back} saveLabel={spec.save||'Lưu thông tin'}
  submitDisabled={handoverUnavailable}
  extra={failureCode==='TIMETABLE_CONFLICT'?<TimetableConflictNotice/>:handoverUnavailable?<>
   <p className="admin-message">{handoverMessage}</p>
   {replacementBlocked&&record.status!=='REJECTED'&&can('EquipmentRequestDetail_IT')&&
    <button type="button" className="admin-text-button" onClick={()=>onNavigate(screenPath('EquipmentRequestDetail_IT',record.id)+(equipmentReturnQuery?'?'+equipmentReturnQuery:''))}>Mở chi tiết yêu cầu</button>}
  </>:null}
 />;
 return <AdminPage title={admissionDocumentsView?'Giấy tờ hồ sơ':recoveryTabs?equipmentRecoveryTitle:screenTitle(code,user)} description={admissionDocumentsView?'':code==='ClassGradebook'&&!id?'Chọn lớp để mở bảng điểm.':spec.description} eyebrow={dashboardRoles[user.role]?.category} code={code}>
  {!showForm&&<AdminMessage error={action?'':error} notice={notice}/>}
  {code==='Attendance_Correction'&&data?.attendanceRestriction&&<p className="admin-message" role="status">{data.attendanceRestriction}</p>}
  {!id&&listNavigation}
  {recoveryTabs&&<EquipmentRecoveryNavigation activeCode={code} user={user} functions={functions} onNavigate={onNavigate}/>}
  {consultationClosed&&code==='AdmissionConsultation'&&<p className="admin-message">{admissionBooked?'Hồ sơ đã hẹn nộp. Quay lại trang chi tiết để tải lên hoặc hủy hồ sơ.':record?.status==='NOT_PROCEEDING'?'Hồ sơ này đã Không tiếp tục đăng ký và đã kết thúc tư vấn. Khi học viên có nhu cầu trở lại, hãy nhập một hồ sơ đăng ký mới.':'Hồ sơ đã gửi và đã kết thúc tư vấn. Chọn Giấy tờ hồ sơ trong danh sách để bổ sung hoặc chỉnh sửa.'}</p>}
  {loading&&!(code==='ClassGradebook'&&record)&&!(!id&&Array.isArray(data?.items))?<AdminLoading/>:!data?<AdminLoading error={error} onRetry={()=>setRevision(v=>v+1)}/>:<>
   {admissionDocumentsView&&record?<section className="admin-card screen-detail">
    <h2>{record.fullName}</h2>
    {data.canSubmitProfile||data.canEditProfile?<AdmissionDocumentUpload key={record.id} record={record} busy={saving} errors={fieldErrors} onLogout={onLogout} editing={data.canEditProfile} initialDocuments={related.documents||[]} onCancel={back} onSave={(values,clear)=>mutate(values,clear,data.canEditProfile?'update-profile':'submit-profile')}/>:<p className="admin-muted">Hồ sơ này hiện không thể tiếp nhận hoặc bổ sung giấy tờ.</p>}
    <button type="button" className="admin-text-button" disabled={saving} onClick={back}><ArrowLeft size={14}/>Quay lại chi tiết hồ sơ</button>
   </section>:showForm?editor
   :isReport?<section className="admin-card screen-report"><div className="screen-toolbar"><label>Từ ngày<input type="date" value={filter.from||data.from} onChange={e=>setFilter(current=>({...current,from:e.target.value}))}/></label><label>Đến ngày<input type="date" value={filter.to||data.to} onChange={e=>setFilter(current=>({...current,to:e.target.value}))}/></label><button type="button" onClick={exportCsv}><Download size={14}/>Xuất CSV</button></div><div className="screen-report-chart">{data.items.map((row,index)=><div key={index}><span>{display(row.name)} · {display(row.status)}</span><meter min="0" max={Math.max(...data.items.map(item=>Number(item.count)),1)} value={Number(row.count)}/><strong>{Number(row.count).toLocaleString('vi-VN')}</strong></div>)}</div><RelatedTable rows={data.items} title="Số liệu trong kỳ"/></section>
   :list&&code==='StudentResults'?<StudentGradeTable data={data} onPage={page=>setFilter(current=>({...current,page}))}/>
   :list?<>
    {data.stats?.length===4?<AdminStats labels={data.stats.map(metric=>metric.label)} values={data.stats.map(metric=>metric.value)}/>:
     <div className="screen-count"><ShieldCheck size={15}/>{data.total} bản ghi trong phạm vi truy cập</div>}
    <section className="admin-card admin-list-card"><header className="admin-card-heading"><div><h2>{spec.title}</h2><p>Tìm kiếm, lọc và mở hồ sơ theo phân công.</p></div><div className="screen-actions">{spec.action&&can(spec.action[1])&&<button type="button" onClick={()=>go(spec.action[1])}><Plus size={15}/>{spec.action[0]}</button>}{code==='ListAssetIncident'&&data.canWrite&&<button type="button" onClick={()=>openAction('create','Ghi nhận sự cố',[{key:'assetId',label:'Thiết bị',type:'select',source:'assets',required:true},{key:'loanId',label:'Biên bản bàn giao liên quan',type:'select',source:'loans'},...actionForms.incident])}><Plus size={15}/>Ghi nhận sự cố</button>}{code==='ListNotification'&&can('SendNotification')&&<button type="button" onClick={()=>go('SendNotification')}><Plus size={15}/>Gửi thông báo</button>}{code==='TimeTable_Manager'&&can('TimeTable_EditSession')&&<button type="button" onClick={()=>go('TimeTable_EditSession')}><Plus size={15}/>Thêm buổi học</button>}</div></header>
    <div className={"screen-toolbar"+(classPlanList?' class-plan-toolbar':'')}><label className="screen-search"><Search size={16}/><input aria-label="Tìm kiếm hồ sơ" type="search" placeholder="Tìm theo mã, tên hoặc nội dung liên quan…" maxLength={200} value={search} onChange={e=>setSearch(e.target.value)}/></label>{classPlanList&&<select aria-label="Năm kế hoạch" value={filter.year} onChange={event=>setFilter(current=>({...current,year:event.target.value,page:0}))}><option value="">Tất cả năm kế hoạch</option>{(options.planYears||[]).map(year=><option key={year} value={year}>{year}</option>)}</select>}{!['grades','sessions'].includes(data.resource)&&<select aria-label="Lọc trạng thái" value={filter.status} onChange={e=>setFilter(current=>({...current,status:e.target.value,page:0}))}><option value="">Tất cả trạng thái</option>{listStatuses.map(key=><option key={key} value={key}>{statusLabel(key,data.resource)}</option>)}</select>}</div>
    {spec.kind==='timetable'?<Timetable rows={data.items} from={filter.from} onWeek={value=>setFilter(current=>({...current,...weekRange(value),page:0}))} onOpen={openRow}/>
     :<div className="admin-table-scroll"><table className="admin-table"><thead><tr>{listColumns.map(key=><th key={key}>{labels[key]}</th>)}<th>Thao tác</th></tr></thead><tbody>{data.items?.map(row=><tr key={row.id}>{listColumns.map(key=><td key={key}>{listCell(row,key,data.resource)}</td>)}<td>{targetFor(row)&&can(targetFor(row))?<button type="button" className="admin-text-button" onClick={()=>openRow(row)}>{rowActionLabel(row)}<ArrowUpRight size={13}/></button>:<span className="admin-muted">Chỉ xem</span>}</td></tr>)}</tbody></table></div>}
    {!data.items?.length&&<div className="admin-empty">Chưa có dữ liệu phù hợp. Các bản ghi sẽ xuất hiện khi được cập nhật vào hệ thống.</div>}
    <AdminPagination page={data.page||0} total={data.total||0} size={25} totalPages={data.totalPages||0} onPage={page=>setFilter(current=>({...current,page}))}/></section>
   </>:record?<>
    {data.resource==='students'?<StudentProfileHeader record={record} badge={<Badge value={record.status} resource="students"/>}/>:
    <section className="admin-card screen-summary"><div><span>{spec.fe}</span><h2>{record.name||record.fullName||record.title||record.code||record.studentName||spec.title}</h2><p>{record.code||record.classCode||''}</p></div>{data.resource==='admissions'?<AdmissionBadges record={record}/>:(record.status||record.state||record.returnStatus)&&<Badge value={data.resource==='requests'?equipmentRequestDisplayStatus(record):record.state||record.returnOutcome||record.returnStatus||record.status} resource={data.resource}/>}</section>}
    {code==='ClassAttendance'?<Attendance record={record} related={related} editable={data.canWrite} restriction={data.attendanceRestriction} onBack={back} onSave={(values,clear)=>mutate(values,clear,'save')} busy={saving} onCorrection={student=>{const params=attendanceDetailSearch(new URLSearchParams(window.location.search));params.set('studentId',student);onNavigate(screenPath('Attendance_Correction',id)+'?'+params);}} canCorrect={can('Attendance_Correction')}
     onFaceScan={data.canWrite&&can('FaceAttendance')?()=>{const params=attendanceDetailSearch(new URLSearchParams(window.location.search)).toString();onNavigate(screenPath('FaceAttendance',id)+(params?'?'+params:''));}:undefined}
     showCode={data.canWrite&&user.role==='LECTURER'} onReload={()=>setRevision(current=>current+1)} onLogout={onLogout}/>
    :code==='ClassGradebook'?<Gradebook key={record.id} record={record} related={related} editable={data.canWrite&&editableClass(record)} busy={saving||loading||gradebookRefreshPending} onBack={back}
     onReload={!loading&&error&&(gradebookRefreshPending||failureCode==='CONFLICT')?()=>setRevision(current=>current+1):undefined}
     onSave={(values,clear,operation)=>mutate(values,clear,operation)}/>
    :<div className="screen-detail-grid"><section className="admin-card screen-detail">{data.resource==='students'?<StudentProfileSections record={record}/>:<><h2>Thông tin hồ sơ</h2><Facts record={data.resource==='admissions'?{...record,enrollmentCourse:record.enrollmentCourse||'Chưa chọn'}:record} showManager={data.resource!=='classes'} hideStorageLocation={data.resource==='assets'}/></>}{code==='ListAdmissionApplicationDetail'&&(record.forwardedAt||!admissionBooked&&data.canEditCourse)&&<p className="admin-muted">{record.forwardedAt?'Khóa học đăng ký đã chốt khi chuyển hồ sơ sang học vụ.':'Có thể chọn và thay đổi khóa học đăng ký đến khi chuyển hồ sơ sang học vụ.'}</p>}{record.content&&<p className="screen-body">{record.content}</p>}{code!=='ListAdmissionApplicationDetail'&&<ProfileDocuments documents={related.documents||[]} legacyEvidence={record.profileEvidence} showCompleteness={Boolean(record.documentStatus)}/>}
     {related.previousLoan&&<p>Thiết bị cũ <strong>{related.previousLoan.assetCode} · {related.previousLoan.assetName}</strong>{related.previousLoan.returnOutcome&&' · '+display(related.previousLoan.returnOutcome)}</p>}
     {related.replacementIncident?.damagePercent!=null&&<p>Thiệt hại đã ghi nhận <strong>{related.replacementIncident.damagePercent}%</strong></p>}
     {replacementBlocked&&<p className="admin-message">Yêu cầu đang chờ quy trình xử lý mất hoặc hỏng thiết bị.</p>}
     {(managesClass||tracksClass)&&<ClassRoster students={related.students} classId={record.id} progress={tracksClass} canOpen={tracksClass&&can('ClassLearnerDetail')} onNavigate={onNavigate}/>}
     {Object.entries(related).filter(([name,rows])=>Array.isArray(rows)&&!['conditions','documents'].includes(name)&&!((code==='ClassDetail'||tracksClass)&&name==='sessions')&&!((managesClass||tracksClass)&&name==='students')&&!(data.resource==='sessions'&&name==='attendance')).map(([name,rows])=><RelatedTable key={name} rows={rows} title={sectionNames[name]||name} onOpen={openRelated(name)}/>)}
     {code==='ClassDetail'&&<ClassSchedule record={record} sessions={related.sessions||[]} canEdit={can('TimeTable_EditSession')} busy={saving} onAdd={()=>openClassSession()} onEdit={openClassSession}/>}
    </section><aside className="admin-card screen-side-actions"><h2>Thao tác hồ sơ</h2>
    {equipmentInventory&&<div className="equipment-request-stock">
     <p role="status">{equipmentInventory.hasType
      ?<>Tồn kho có thể cấp <strong>{equipmentInventory.available}</strong> · Yêu cầu <strong>{equipmentInventory.required}</strong></>
      :'Yêu cầu cũ chưa chọn loại thiết bị. Giảng viên cần gửi lại yêu cầu.'}</p>
     {equipmentInventory.automaticRejectionReason&&<p className="field-error">{equipmentInventory.automaticRejectionReason}</p>}
     <button type="button" className="admin-text-button" disabled={saving} onClick={()=>setRevision(current=>current+1)}>Kiểm tra lại tồn kho</button>
    </div>}
{actionButtons}{related.conditions&&<ClosureConditions
     record={record}
     conditions={related.conditions}
     showAcademicDetails={user.role==='MANAGER'}
     canWrite={data.canWrite}
     can={can}
     go={go}
     completion={related.completion}
     onClose={()=>{if(window.confirm('Xác nhận đóng hồ sơ khi đã đủ điều kiện?'))run('close');}}
     code={code}
     busy={saving}
    />}<button type="button" className="admin-text-button" onClick={back}><ArrowLeft size={14}/>Quay lại</button></aside></div>}
   </>:null}
  </>}
  {action&&<ActionEditor title={action.title} action={action.key} fields={action.fields} record={{...record,...action.override}}
   options={options} code={code} busy={saving} errors={fieldErrors} error={error}
   onSave={(values,clear)=>mutate(values,clear,action.key)}
   onClose={()=>{setAction(null);setError('');}}>
   {action.key==='cancel-admission'&&<p className="admin-muted">Hồ sơ của <strong>{record.fullName}</strong> sẽ chuyển sang trạng thái Không tiếp tục đăng ký.</p>}
   {action.key==='create-student-account'&&<p>Thông tin đăng nhập của <strong>{record.fullName}</strong> sẽ được gửi đến <strong>{record.email}</strong>.</p>}
   {action.key==='confirm-recovery'&&<p className="admin-muted">{record.loanReturnedAt?'Thiết bị đã được nhận lại khi kiểm tra trả.':'Biên bản bàn giao của học viên sẽ được đóng với hiện trạng theo đánh giá kỹ thuật.'} Sau khi xác nhận, sự cố chuyển sang Đã giải quyết.</p>}
  </ActionEditor>}
 </AdminPage>;
}
function Timetable({rows,from,onWeek,onOpen}){const days=Array.from({length:7},(_,i)=>{const day=new Date(from+'T12:00:00');day.setDate(day.getDate()+i);return day;});const shift=offset=>{const next=new Date(from+'T12:00:00');next.setDate(next.getDate()+offset);onWeek(next);};return <><div className="screen-calendar-controls"><button type="button" className="admin-secondary" onClick={()=>shift(-7)}>Tuần trước</button><input type="date" aria-label="Chọn tuần học" value={from} onChange={e=>{if(e.target.value)onWeek(new Date(e.target.value+'T12:00:00'));}}/><button type="button" className="admin-secondary" onClick={()=>shift(7)}>Tuần sau</button></div><div className="admin-table-scroll"><div className="screen-week">{days.map(day=><section key={day.toISOString()}><h3>{day.toLocaleDateString('vi-VN',{weekday:'short',day:'2-digit',month:'2-digit'})}</h3>{(rows||[]).filter(row=>new Date(row.startsAt).toDateString()===day.toDateString()).sort((a,b)=>a.startsAt.localeCompare(b.startsAt)).map(row=><button type="button" key={row.id} onClick={()=>onOpen(row)}><time>{new Date(row.startsAt).toLocaleTimeString('vi-VN',{hour:'2-digit',minute:'2-digit'})} – {new Date(row.endsAt).toLocaleTimeString('vi-VN',{hour:'2-digit',minute:'2-digit'})}</time><strong>{row.title}</strong><span>{row.classCode}</span><span>{row.room} · {row.lecturerName}</span></button>)}</section>)}</div></div></>;}
const faceCheckIn=row=>{const time=row.checkedInAt?new Date(row.checkedInAt).toLocaleTimeString('vi-VN',{timeZone:'Asia/Ho_Chi_Minh',hour:'2-digit',minute:'2-digit'}):'';return row.checkInMethod==='FACE'&&time?'Khuôn mặt · '+time:row.checkInMethod==='SELF'&&time?'Tự điểm danh · '+time:row.checkInMethod==='MANUAL'?'Thủ công':'—';};
function Attendance({record,related,editable,restriction,busy,onBack,onSave,onCorrection,canCorrect,onFaceScan,showCode,onReload,onLogout}){
 const [rows,setRows]=useState(related.attendance||[]),dirty=useUnsavedChanges();
 useEffect(()=>{setRows(related.attendance||[]);dirty.current=false;},[related]);
 const locked=record.attendanceFinalized;
 const canEdit=editable&&!locked;
 const showCorrection=canEdit&&canCorrect;
 function updateRow(student,change){
  dirty.current=true;
  setRows(current=>current.map(row=>row.studentId===student?{...row,...change}:row));
 }
 const save=finalize=>onSave({version:record.version,records:rows.filter(row=>finalize||row.status).map(row=>({studentId:row.studentId,status:row.status||'',note:row.note||''})),finalize},()=>{dirty.current=false;});
 return <section className="admin-card screen-detail attendance-detail">
  <header className="screen-section-header"><h2>Danh sách điểm danh</h2><span>{locked?'Đã chốt điểm danh':'Chưa chốt'}</span></header>
  {restriction&&!locked&&<p className="admin-message" role="status">{restriction}</p>}
  {canEdit&&onFaceScan&&<div className="screen-actions" style={{marginBottom:16,justifyContent:'flex-start'}}>
   <button type="button" disabled={busy} onClick={onFaceScan}><ScanFace size={15} aria-hidden="true"/>Điểm danh bằng khuôn mặt</button>
   <span className="admin-muted">Học viên nhìn vào camera, hệ thống tự ghi nhận Có mặt / Đi muộn. Sau đó quay lại đây để chốt.</span>
  </div>}
  {canEdit&&showCode&&<div className="attendance-code">
   <CheckInCodeCard sessionId={record.id} sessionTitle={record.title+(record.classCode?' · '+record.classCode:'')} sessionVersion={record.version}
    onReload={onReload?()=>{if(dirty.current&&!window.confirm('Bạn có thay đổi chưa lưu. Tải lại danh sách sẽ bỏ các thay đổi này?'))return;onReload();}:undefined}
    onLogout={onLogout}/>
  </div>}
  <div className="admin-table-scroll"><table className="admin-table">
   <thead><tr><th>Học viên</th><th>Trạng thái</th><th>Ghi nhận</th><th>Ghi chú</th>{showCorrection&&<th>Điều chỉnh</th>}</tr></thead>
   <tbody>{rows.map(row=><tr key={row.studentId}>
    <td>{row.studentName}</td>
    <td>{canEdit?<select aria-label={'Điểm danh '+row.studentName} value={row.status||''} disabled={busy}
     onChange={event=>updateRow(row.studentId,{status:event.target.value})}>
     <option value="">Chọn trạng thái</option>
     {['PRESENT','LATE','EXCUSED','ABSENT'].map(status=><option key={status} value={status}>{statuses[status]}</option>)}
    </select>:display(row.status)}</td>
    <td>{faceCheckIn(row)}</td>
    <td>{canEdit?<input aria-label={'Ghi chú '+row.studentName} value={row.note||''} disabled={busy} maxLength={1000}
     onChange={event=>updateRow(row.studentId,{note:event.target.value})}/>:row.note||'—'}</td>
    {showCorrection&&<td><button type="button" className="admin-text-button" disabled={busy} onClick={()=>onCorrection(row.studentId)}>Điều chỉnh</button></td>}
   </tr>)}</tbody>
  </table></div>
  {!rows.length&&<p className="admin-muted">Chưa có học viên đang học trong lớp.</p>}
  <footer className="screen-actions attendance-actions">
   <button type="button" className="admin-secondary attendance-back" disabled={busy} onClick={onBack}><ArrowLeft size={14} aria-hidden="true"/>Quay lại</button>
   {canEdit&&<><button type="button" className="admin-secondary" disabled={busy||!rows.length} onClick={()=>save(false)}>Lưu tạm</button><button type="button" disabled={busy||!rows.length||rows.some(row=>!row.status)} onClick={()=>save(true)}>Lưu & hoàn tất</button></>}
  </footer>
 </section>;
}
function StudentGradeTable({data,onPage}){
 const grades=data.items||[];
 return <section className="admin-card admin-list-card" aria-label="Điểm đã công bố">
  <div className="admin-card-heading"><p>Điểm cuối kỳ phải trên 4 và điểm tổng kết từ 5 trở lên để đạt yêu cầu.</p></div>
  {grades.length>0?<div className="admin-table-scroll">
   <table className="admin-table">
    <thead><tr><th scope="col">Mã lớp</th><th scope="col">Đầu điểm</th><th scope="col">Điểm (thang 10)</th><th scope="col">Ngày công bố</th></tr></thead>
    <tbody>{grades.map(grade=><tr key={grade.id}>
     <td>{grade.classCode}</td><td>{grade.title}</td><td>{grade.score??'—'}</td><td>{display(grade.publishedAt,'publishedAt')}</td>
    </tr>)}</tbody>
   </table>
  </div>:<div className="admin-empty">Giảng viên chưa công bố điểm cho bạn.</div>}
  <AdminPagination page={data.page||0} total={data.total||0} size={data.size||25} totalPages={data.totalPages||0} onPage={onPage}/>
 </section>;
}
