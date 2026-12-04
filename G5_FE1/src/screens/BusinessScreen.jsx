import {useEffect,useRef,useState} from 'react';
import {ArrowLeft,ArrowUpRight,CalendarDays,Check,Download,Plus,RefreshCw,ScanFace,Search,ShieldCheck,TriangleAlert} from 'lucide-react';
import {api} from '../api';
import {dashboardRoles} from '../roles';
import {AdminDialog,AdminLoading,AdminMessage,AdminPage,AdminPagination,AdminStats} from '../admin/AdminUI';
import {canScreen,contractPreparationPath,contractPreparationReturnPath,contractQueueReturnPath,equipmentRecoveryTitle,equipmentRequestFolderPath,hasEquipmentRecoveryTabs,otherEquipmentPath,screenPath,screens,screenTitle} from './access';
import {EquipmentRecoveryNavigation} from './EquipmentRequestNavigation';
import {actionForms,columns,defaults,display,filterStates,forms,formBacks,labels,statuses,targets} from './definitions';
import ScreenForm,{Evidence,Fields,localDateTime,optionLabel,prepareValues,useUnsavedChanges} from './ScreenForm';
import './screens.css';
import './calendar.css';
import TimetableConflictNotice from './TimetableConflictNotice';
import CheckInCodeCard from './face/CheckInCodeCard';
import AdmissionExcelImport from './AdmissionExcelImport';
import AdmissionDocumentUpload from './AdmissionDocumentUpload';
import ProfileDocuments from './ProfileDocuments';
import {admissionStatus} from './admissionDocuments';
import {admissionHome} from './admissionDashboard';
import {canRecordConsultation} from './admissionConsultation';
import ClassEnrollment from './ClassEnrollment';
import ClassSchedule from './ClassSchedule';
import Gradebook from './Gradebook';
import ContractPdfActions from './ContractPdfActions';
import ContractSigningDetails from './ContractSigningDetails';
import {canProvisionContract,canReviewSignedScan,canSendContract,changeDraftSelection,refreshDraftSelection} from './contractSigning';
import {ContractDraftDialog,ContractDraftList} from './ContractDraftList';
import StudentContractPayment from './StudentContractPayment';
import StudentPaymentReview from './StudentPaymentReview';
import {StudentProfileHeader,StudentProfileSections} from './StudentProfile';
import {compensationMailLabels,damageFields,equipmentRequestDisplayStatus,lostEquipmentDamagePercent,replacementTypes} from './equipmentReplacement';
import EquipmentHandoverDownload from './EquipmentHandoverDownload';
import {DepositSettlementOverview,RefundReview,displayRefundMoney,refundConfirmationLabel,refundRequestFields,refundRequestPayload,refundRequestValues,refundSettlementFields,refundSettlementPayload} from './EquipmentRefund';
import {attendanceDetailSearch,attendanceReturnSearch} from './attendanceSchedule';
import ClosureConditions from './ClosureConditions';
import StudentRetakeOffer,{StudentRetakeList} from './StudentRetakeOffer';

const empty={},newForms=new Set(['AddCourse','AddClass','AddTrainingContract','AddAsset','AddEquipmentRequest','SendNotification','TimeTable_EditSession']);
const editableClass=classroom=>!['COMPLETED','CANCELLED'].includes(classroom.status);
function weekRange(value=new Date()){const monday=new Date(value);monday.setHours(12,0,0,0);monday.setDate(monday.getDate()-(monday.getDay()+6)%7);const sunday=new Date(monday);sunday.setDate(sunday.getDate()+6);const day=date=>new Date(date.getTime()-date.getTimezoneOffset()*60000).toISOString().slice(0,10);return {from:day(monday),to:day(sunday)};}
const sectionNames={history:'Lịch sử xử lý',enrollments:'Lớp học đang tham gia',contracts:'Hợp đồng liên quan',classes:'Các lớp học',students:'Danh sách học viên',sessions:'Lịch học',transactions:'Giao dịch theo hợp đồng',loans:'Biên bản thiết bị',maintenance:'Phiếu bảo trì',incidents:'Sự cố liên quan',settlements:'Kết quả quyết toán',assessments:'Cấu hình đầu điểm',lecturers:'Giảng viên đủ điều kiện',instruction:'Hướng dẫn thanh toán'};
sectionNames.signingHistory='Lịch sử ký hợp đồng';
const requestStatusLabels={NEW:'Chờ tiếp nhận',PREPARING:'Đã tiếp nhận'};
const statusLabel=(value,resource)=>(resource==='requests'&&requestStatusLabels[value])||display(value,resource==='deposits'?'refundStage':undefined);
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
  {key==='email'&&record.emailHasAccount&&<span className="admission-email-warning"><TriangleAlert size={13} aria-hidden="true"/>Email này đã được dùng để tạo tài khoản.</span>}
 </dd>
</div>)}</dl>;}
function RelatedTable({rows,title,onOpen}){if(!rows?.length)return <section className="screen-related"><h3>{title}</h3><p className="admin-muted">Chưa có dữ liệu được ghi nhận.</p></section>;const keys=[...new Set(rows.flatMap(Object.keys))].filter(key=>labels[key]).slice(0,7);return <section className="screen-related"><h3>{title}</h3><div className="admin-table-scroll"><table className="admin-table"><thead><tr>{keys.map(key=><th key={key}>{labels[key]}</th>)}{onOpen&&<th>Thao tác</th>}</tr></thead><tbody>{rows.map((row,index)=><tr key={row.id||index}>{keys.map(key=><td key={key}>{/Evidence$|^evidence$|^approvalReference$/.test(key)?<Evidence value={row[key]}/>:display(row[key],key)}</td>)}{onOpen&&<td><button type="button" className="admin-text-button" onClick={()=>onOpen(row)}>Xem<ArrowUpRight size={13}/></button></td>}</tr>)}</tbody></table></div></section>;}
function ActionEditor({title,action,fields,record,options,code,busy,errors,error,onSave,onClose,children}){
 const [values,setValues]=useState(()=>({...defaults,...record,returnedAt:localDateTime(new Date().toISOString()),assets:[],recipients:[]})),[uploading,setUploading]=useState(false);
 const [reasonError,setReasonError]=useState(''),dirty=useUnsavedChanges();
 const assessing=action==='confirm-damage',lossAssessment=assessing&&record.requestType==='LOST_REPLACEMENT';
 const percent=lossAssessment?lostEquipmentDamagePercent:(values.damagePercent??'');
 const assessmentRejected=assessing&&percent==='0';
 const shownFields=assessing?damageFields(lossAssessment,percent):fields;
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
  if(assessing){
   onSave({version:values.version,damagePercent:percent,damageNote:values.damageNote,
    oldEquipmentConfirmed:Boolean(values.oldEquipmentConfirmed),damageEvidence:values.damageEvidence},clearDirty);
   return;
  }
  const payload=action==='update-email'?{version:values.version,email:values.email}:prepareValues(values,fields);
  onSave(payload,clearDirty);
 };
 const submitLabel=lossAssessment?'Xác nhận mất thiết bị':assessmentRejected?'Từ chối cấp thiết bị mới':({'request-refund':'Gửi kế toán','update-email':'Lưu email',reject:'Xác nhận từ chối','confirm-damage':'Xác nhận thiệt hại','confirm-deposit-refund':refundConfirmationLabel}[action]||'Xác nhận');
 return <AdminDialog title={title} onClose={onClose} busy={busy||uploading}><form className="admin-dialog-body screen-action-form" onSubmit={submit} aria-busy={busy||uploading}><AdminMessage error={error}/>
  {children}
  {assessing&&<p className="admin-muted">{lossAssessment?<>Mất thiết bị áp dụng mức thiệt hại <strong>{percent}%</strong>.</>:'Chọn 0% để từ chối cấp mới và giữ thiết bị cũ cho học viên.'} {assessmentRejected?'':'Hệ thống gửi email yêu cầu nộp bồi thường. Chỉ cấp thiết bị mới sau khi kế toán xác nhận đã nhận đủ tiền.'}</p>}
  <fieldset disabled={busy||uploading}><Fields fields={shownFields} values={values} setValue={(key,value)=>{dirty.current=true;if(key==='rejectionReason')setReasonError('');setValues(current=>({...current,[key]:value}));}} options={options} errors={reasonError?{...errors,rejectionReason:reasonError}:errors} code={code} disabled={busy} onUploading={setUploading}/></fieldset>
  {assessing&&Number(percent)>0&&<p className="admin-message">Bồi thường cần nộp <strong>{display(Number(percent)*record.equipmentDeposit/100,'compensationDue')}</strong></p>}
  <div className="admin-dialog-actions"><button type="button" className="admin-secondary" onClick={onClose} disabled={busy||uploading} data-initial-focus>Hủy</button><button type="submit" disabled={busy||uploading}><Check size={14}/>{busy||uploading?'Đang xử lý…':submitLabel}</button></div></form></AdminDialog>;
}

export default function BusinessScreen({code,accountId:id,user,functions=[],onNavigate,onLogout,onChanged,initialNotice='',listNavigation=null,previousHref,contractTab}){
 const spec=screens[code],[data,setData]=useState(null),[loading,setLoading]=useState(true),[error,setError]=useState(''),[notice,setNotice]=useState(initialNotice),[fieldErrors,setFieldErrors]=useState({}),[failureCode,setFailureCode]=useState(''),[revision,setRevision]=useState(0),[saving,setSaving]=useState(false),[action,setAction]=useState(null),[search,setSearch]=useState(()=>code==='PaymentStatus_Admissions'?(new URLSearchParams(window.location.search).get('q')||'').slice(0,200):''),[filter,setFilter]=useState(()=>({q:search,status:contractTab==='active'?'ACTIVE':'',year:'',page:0,from:'',to:'',...(contractTab?{tab:contractTab}:{}),...(screens[code].kind==='timetable'?weekRange():{})}));
 const controllerRef=useRef(null),pending=useRef(false),mounted=useRef(false);
 const [editingProfile,setEditingProfile]=useState(false);
 const [gradebookRefreshPending,setGradebookRefreshPending]=useState(false);
 const [draftSelection,setDraftSelection]=useState(()=>new Map()),[draftDialog,setDraftDialog]=useState(null);
 const isReport=spec.kind==='report',record=data?.record,related=data?.related||empty,options=data?.options||empty,can=target=>canScreen(target,user,functions);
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
  :assessmentPending?'Hãy mở chi tiết yêu cầu để xác nhận mức thiệt hại trước khi bàn giao.'
  :compensationPending?'Chờ kế toán xác nhận đã nhận đủ tiền bồi thường để bàn giao.'
  :handoverAccepted?'Chưa có thiết bị khả dụng để bàn giao cho yêu cầu này.':'Hãy tiếp nhận yêu cầu trước khi chuẩn bị bàn giao.';
 const managesContractList=code==='ListTrainingContract'&&user.role==='MANAGER';
 const contractListTitle=contractTab==='preparation'?'Hợp đồng đang xử lý':
  contractTab==='active'?(filter.status==='COMPLETED'?'Hợp đồng đã kết thúc':'Hợp đồng đang hoạt động'):spec.title;
 const itIncidentList=code==='ListAssetIncident'&&user.role==='IT_SUPPORT';
 const itRecoveryList=code==='ListAssetRecovery'&&user.role==='IT_SUPPORT';
 const recoveryTabs=!id&&(itRecoveryList||itIncidentList)&&hasEquipmentRecoveryTabs(user,functions);
 const showOutcomeFilters=itIncidentList||(itRecoveryList&&!recoveryTabs);
 const listColumns=itIncidentList?['assetCode','studentName','returnOutcome','compensationDue','status']:columns[data?.resource]||[];
 const listStatuses=contractTab==='active'?['ACTIVE','COMPLETED']:
  contractTab==='preparation'?['DRAFT','SENT_FOR_SIGNATURE','SIGNATURE_REVIEW','SIGNED','CANCELLED']:
  code==='DepositList'?['PENDING','WAIT_STUDENT','SETTLED']:[...(filterStates[data?.resource]||[]),...(showOutcomeFilters?['LOST_EQUIPMENT','DAMAGED_EQUIPMENT']:[])];
 const canSendDrafts=managesContractList&&can('ContractSignature'),canManageDrafts=managesContractList&&can('EditTrainingContract');
 const refundContext=related.refundContext||empty,refundReview=related.refundReview?.[0],depositSettlement=related.settlements?.[0];
 const isEquipmentReturn=['ListAssetDetail','Recovery_Withdrawal'].includes(code);
 useEffect(()=>{mounted.current=true;return()=>{mounted.current=false;controllerRef.current?.abort();};},[]);
 useEffect(()=>{const timer=setTimeout(()=>setFilter(current=>current.q===search?current:{...current,q:search,page:0}),300);return()=>clearTimeout(timer);},[search]);
 useEffect(()=>{const controller=new AbortController();setLoading(true);setError('');const params=new URLSearchParams(filter);api('/api/workspace/screens/'+code+(id?'/'+id:'')+'?'+params,{signal:controller.signal}).then(result=>{
  if(controller.signal.aborted)return;
  if(code==='ListTrainingContract'&&filter.page>0&&filter.page>=result.totalPages){setFilter(current=>({...current,page:Math.max(0,result.totalPages-1)}));return;}
  setData(result);
  if(code==='ClassGradebook')setGradebookRefreshPending(false);
  if(code==='ListTrainingContract'&&result.items)setDraftSelection(current=>refreshDraftSelection(current,result.items));
 }).catch(cause=>{if(!controller.signal.aborted){if(cause.status===401)onLogout();else setError(cause.message);}}).finally(()=>{if(!controller.signal.aborted)setLoading(false);});return()=>controller.abort();},[code,id,filter,revision]);
 const go=(target,key)=>onNavigate(screenPath(target,key));
 function handleAdmissionImported(result){
  setError('');setNotice(result.notice||`Đã nhập ${result.importedCount} hồ sơ học sinh.`);
  setSearch('');setFilter(current=>({...current,q:'',status:'',page:0}));setRevision(value=>value+1);onChanged?.();
 }
 function paymentUpdated(message){setNotice(message||'Đã cập nhật trạng thái thanh toán.');setRevision(value=>value+1);onChanged?.();}
 async function mutate(values,clearDirty,actionName=null,targetId=id){
  if(pending.current)return false;pending.current=true;setSaving(true);setError('');setNotice('');setFieldErrors({});setFailureCode('');const controller=new AbortController();controllerRef.current=controller;
  try{const response=await api('/api/workspace/screens/'+code+(targetId?'/'+targetId:actionName?'/new':'')+(actionName?'/actions/'+actionName:''),{method:'POST',body:JSON.stringify(values),signal:controller.signal});if(!mounted.current)return false;clearDirty?.();onChanged?.();setAction(null);const params=new URLSearchParams(window.location.search);let path=code==='TimeTable_EditSession'&&params.has('returnClassId')&&can('ClassDetail')?screenPath('ClassDetail',values.classId):destination(response);
   if(code==='Attendance_Correction'&&params.get('returnAttendance')==='1')path+='?'+attendanceDetailSearch(params);
   if(code==='AssetHandover'&&response.screen==='AssetHandover_Receipt'){
    if(!can(response.screen))path=equipmentReturnPath||window.location.pathname;
    else if(equipmentReturnQuery)path+='?'+equipmentReturnQuery;
   }
   if(path===window.location.pathname){if(code==='ClassGradebook')setGradebookRefreshPending(true);setRevision(current=>current+1);setNotice(response.notice);}else onNavigate(path,{notice:response.notice});return true;
  }catch(cause){if(!mounted.current||controller.signal.aborted)return false;if(cause.status===401)onLogout();else{setError(cause.message);setFailureCode(cause.code||'');setFieldErrors(cause.fields||{});if(cause.code==='TIMETABLE_CONFLICT')setFieldErrors(current=>({...current,startsAt:cause.message}));}return false;}
  finally{pending.current=false;if(mounted.current&&!controller.signal.aborted)setSaving(false);}
 }
 function openDraftDialog(kind,rows){setError('');setFieldErrors({});setDraftDialog({kind,rows});}
 function saveDraftAction(key,targetId,values){
  return mutate(values,()=>{
   if(managesContractList)setDraftSelection(current=>changeDraftSelection(current,draftDialog.rows,false));
   setDraftDialog(null);
  },key,targetId);
 }
 function openAction(key,title,fields=actionForms[key],override={}){setError('');setFieldErrors({});setAction({key,title,fields,override});}
 const run=(key,payload=empty)=>mutate({version:record?.version,...payload},null,key);
 function targetFor(row){if(code==='TimeTable_Conflict')return 'TimeTable_EditSession';if(code==='ListClass_Lecturer')return 'ClassDetail_Lecturer';if(code==='StudentAssets')return 'StudentAssetReceipt';if(code==='AssetHandover_Receipt')return 'AssetHandover_Receipt';if(code==='TuitionDetail_Student')return 'TuitionDetail_Student';if(code==='PaymentStatus_Admissions')return user.role==='HR'?'PaymentStatus_Admissions':'TrainingContractDetail';if(spec.kind==='timetable'||code==='ClassGradebook')return code;return targets[data?.resource];}
 function openRow(row){const target=targetFor(row);if(target&&can(target))go(target,row.id);}
 function rowActionLabel(row){
  if(code!=='ClassGradebook')return 'Xem chi tiết';
  return data.canWrite&&editableClass(row)?'Nhập điểm':'Xem bảng điểm';
 }
 const genericBack=spec.back||formBacks[code];
 const back=()=>{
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
  if(code==='AddTrainingContract'&&can('ListStudentAccount')){
   const queue=contractQueueReturnPath(new URLSearchParams(window.location.search),previousHref);
   if(queue){onNavigate(queue);return;}
  }
  if(code==='AddTrainingContract'&&can('ListTrainingContract')){
   const queue=contractPreparationReturnPath(new URLSearchParams(window.location.search));
   if(queue){onNavigate(queue);return;}
  }
  if(code==='TrainingContractDetail'&&user.role==='MANAGER'&&can('ListTrainingContract')&&record&&!['ACTIVE','COMPLETED'].includes(record.status)){
   onNavigate(contractPreparationPath());return;
  }
  if(user.role==='ADMIN'&&code==='ClassDetail'&&can('CourseSchedules')){onNavigate(screenPath('CourseSchedules')+(record?.courseId?'?'+new URLSearchParams({courseId:record.courseId,year:record.planYear||''}):''));return;}
  if(code==='ListAdmissionApplicationDetail'&&record&&can(admissionHome(record))){const home=admissionHome(record);onNavigate(screenPath(home)+(home==='ListAdmissionEnrollment'?'?tab='+(record.forwardedAt?'forwarded':'waiting'):''));return;}
  const returnClassId=new URLSearchParams(window.location.search).get('returnClassId');
  if(code==='TimeTable_EditSession'&&/^[0-9a-f-]{36}$/i.test(returnClassId||'')&&can('ClassDetail')){go('ClassDetail',returnClassId);return;}
  if(genericBack&&can(genericBack)){
   const backId=['list','notifications','timetable','report'].includes(screens[genericBack]?.kind)||genericBack==='StudentProfileDetail_Student'?null:genericBack==='AssetHandover'?record?.requestId:id;
   if(genericBack!=='AssetHandover'||backId){go(genericBack,backId);return;}
  }
  const fallback={courses:user.role==='LECTURER'?'ListClass_Lecturer':'ListCourse',classes:user.role==='ADMIN'?'CourseSchedules':user.role==='LECTURER'?'ListClass_Lecturer':'ListClass',requests:user.role==='IT_SUPPORT'?'ListEquipmentRequest_IT':'ListEquipmentRequest',loans:user.role==='STUDENT'?'StudentAssets':'ListAssetRecovery',tuition:user.role==='STUDENT'?'TuitionDetail_Student':user.role==='ACCOUNTANT'?'ListTuitionManagement':'PaymentStatus_Admissions',contracts:'ListTrainingContract',students:user.role==='STUDENT'?'StudentProfileDetail_Student':'ListStudent',assets:'ListAsset',incidents:'ListAssetIncident',notifications:'ListNotification',closures:'ListTrainingClosure',payments:'ListPayment'}[data?.resource];
  if(fallback&&can(fallback))go(fallback);else onNavigate('dashboard');
 };
 const openClassSession=session=>onNavigate(screenPath('TimeTable_EditSession',session?.id)+'?classId='+encodeURIComponent(record.id)+'&returnClassId='+encodeURIComponent(record.id));
 const openRelated=(name)=>{const target=name==='contracts'?(user.role==='STUDENT'?'TuitionDetail_Student':'TrainingContractDetail'):name==='transactions'?'PaymentDetail':name==='sessions'?'ClassAttendance':name==='classes'?(user.role==='LECTURER'?'ClassDetail_Lecturer':'ClassDetail'):name==='loans'||(name==='history'&&data?.resource==='assets')?(user.role==='STUDENT'?'StudentAssetReceipt':'AssetHandover_Receipt'):name==='incidents'?'AssetIncidentDetail':null;return target&&can(target)?row=>go(target,row.id):null;};
 const actionButtons=[];
 function addButton(key,label,handler,disabled=false){actionButtons.push(<button key={key} type="button" className="admin-secondary" disabled={saving||disabled} onClick={handler}>{label}</button>);}
 if(record){
  if(code==='ListAdmissionApplicationDetail'){
   if(data.canConsult&&can('AdmissionConsultation'))addButton('consultation','Ghi nhận tư vấn',()=>go('AdmissionConsultation',record.id));
   else{
    if(data.canEditCourse)addButton('update-course',record.enrollmentCourse?'Đổi khóa học':'Chọn khóa học',()=>openAction('update-course','Khóa học đăng ký',[{key:'enrollmentCourse',label:'Khóa học đăng ký',type:'select',source:'enrollmentCourses',required:true,wide:true}]));
    if(data.canEditEmail)addButton('update-email','Sửa email',()=>openAction('update-email','Sửa email học viên'));
   }
  }
  if(code==='ListAdmissionApplicationDetail'&&data.canEditProfile)addButton('edit-profile','Bổ sung / chỉnh sửa hồ sơ',()=>setEditingProfile(true),editingProfile);
  for(const [label,target] of Array.isArray(spec.actions)?spec.actions:[])if(can(target)){let nextId=record.id;if(target==='AddEquipmentRequest'){addButton(target,label,()=>onNavigate(screenPath(target)+'?classId='+record.id));continue;}
   if(target==='AddTrainingContract'&&data.resource==='admissions'&&!['PROFILE_PENDING','PROFILE_CREATED'].includes(record.status))continue;
   if(target==='AddTrainingContract'){addButton(target,label,()=>onNavigate(screenPath(target)+'?consultationId='+record.id));continue;}
   if(target==='ClassAttendance')continue; // A session is selected from the actual timetable below.
   if(['list','timetable','notifications','report'].includes(screens[target]?.kind))nextId=null;
   if(data.resource==='students'&&target==='TuitionDetail_Student')nextId=null;
   if(target==='AssetHandover'){
    if(handoverAccepted&&hasHandoverLearner&&!replacementBlocked)addButton(target,label,()=>onNavigate(screenPath(target,record.id)+(equipmentReturnQuery?'?'+equipmentReturnQuery:'')));
    continue;
   }
   if(target==='EditClass'&&data.resource==='assignments')nextId=record.classId;
   if(target==='EditClass'&&data.resource==='classes'&&['COMPLETED','CANCELLED'].includes(record.status))continue;
   if(target==='TrainingContractDetail'&&data.resource==='students')continue;
   if(target==='ListClass'){addButton(target,label,()=>go(target));continue;}
   if(target==='EditTrainingContract'&&!canSendContract(record))continue;
   if(target==='ContractSignature'&&!canReviewSignedScan(record))continue;
   addButton(target,label,()=>go(target,nextId));
  }
  if(code==='TrainingContractDetail'&&canSendContract(record)&&can('ContractSignature'))addButton('send-for-signature','Gửi tuyển sinh in & ký',()=>openDraftDialog('send',[record]));
  if(code==='TrainingContractDetail'&&canProvisionContract(record)&&!record.studentId&&can('ListStudentAccount'))addButton('create-account','Tạo tài khoản theo email hợp đồng',()=>onNavigate(screenPath('ListStudentAccount')+'?q='+encodeURIComponent(record.studentEmail||'')));
  if(code==='EquipmentRequestDetail_IT'&&data.canWrite&&record.status==='NEW'){
   const automaticReason=equipmentInventory?.automaticRejectionReason;
   const rejectionFields=automaticReason?actionForms.reject.map(field=>({...field,readOnly:true})):actionForms.reject;
   if(record.requestType==='INITIAL'){
    if(can('ListEquipmentRequest_IT'))addButton('request-folder','Mở thư mục tiếp nhận',()=>onNavigate(equipmentRequestFolderPath(record.classId||'unassigned')));
   }else if(!replacementBlocked)addButton('prepare','Tiếp nhận yêu cầu',()=>run('prepare'),!equipmentInventory?.canAccept);
   if(!replacementRequest)addButton('reject','Từ chối yêu cầu',()=>openAction('reject','Từ chối yêu cầu cấp thiết bị',
    rejectionFields,{rejectionReason:automaticReason||''}));
  }
  if(code==='EquipmentRequestDetail_IT'&&data.canWrite&&assessmentPending&&related.previousLoan&&!related.previousLoan.returnedAt&&
   (record.status==='NEW'||handoverAccepted)){
   const lost=record.requestType==='LOST_REPLACEMENT';
   addButton('confirm-damage',lost?'Xác nhận mất thiết bị':'Xác nhận thiệt hại',()=>openAction('confirm-damage',
    lost?'Xác nhận mất thiết bị':'Xác nhận thiệt hại thiết bị',[],{equipmentDeposit:related.equipmentDeposit}));
  }
  if(code==='AutoAssignmentDetail'&&data.canWrite)addButton('confirm','Xác nhận đã kiểm tra',()=>run('confirm'),record.assignmentStatus==='CONFIRMED');
  if(code==='ClassDetail'&&!record.planFixed&&can('TimeTable_EditSession')&&['PLANNED','ACTIVE'].includes(record.status))addButton('add-session','Xếp lịch học cho lớp',()=>openClassSession());
  if(code==='AssetDetail'&&data.canWrite&&related.maintenance?.some(item=>item.status==='OPEN'))addButton('complete-maintenance','Hoàn tất bảo trì',()=>openAction('complete-maintenance','Hoàn tất bảo trì'));
  if(code==='ViewNotification'&&!record.readAt)addButton('read','Đánh dấu đã đọc',()=>run('read'));
  if(code==='ViewNotification'&&record.targetScreen&&can(record.targetScreen))addButton('target',record.targetScreen==='StudentRetake'?'Đăng ký học lại':'Mở nội dung liên quan',()=>go(record.targetScreen,record.targetId));
  if(code==='PaymentDetail'&&data.canWrite&&record.status==='PENDING'){addButton('confirm','Xác nhận thanh toán',()=>openAction('confirm','Đối soát và xác nhận thanh toán'));addButton('mismatch','Ghi nhận sai lệch',()=>openAction('mismatch','Ghi nhận sai lệch'));}
  if(code==='TuitionDetail'&&user.role==='ACCOUNTANT'&&record.status==='SIGNED'&&Number(record.tuitionDue)===0)addButton('activate-zero','Xác nhận hợp đồng miễn học phí',()=>openAction('activate-zero','Xác nhận nghĩa vụ học phí bằng 0',[{key:'changeNote',label:'Căn cứ xác nhận miễn học phí',type:'textarea',required:true}]));
  if(['PaymentDetail','PaymentDetail_Mismatch'].includes(code)&&record.status==='MISMATCH'&&can('PaymentDetail_Mismatch'))addButton('resolve','Ghi nhận đã làm rõ',()=>code==='PaymentDetail_Mismatch'?openAction('resolve','Kết quả làm rõ sai lệch'):go('PaymentDetail_Mismatch',id));
  if(isEquipmentReturn&&data.canWrite&&!record.returnedAt)addButton('recover','Kiểm tra & xác nhận trả',()=>openAction('confirm','Ghi nhận thiết bị đã thực nhận',actionForms.recover));
  if(isEquipmentReturn&&data.canWrite&&record.returnedAt&&refundContext.canRequest){
   addButton('request-refund',refundReview?'Cập nhật phiếu hoàn cọc':'Lập phiếu hoàn cọc',()=>openAction(
    'request-refund','Phiếu đề nghị hoàn cọc gửi kế toán',refundRequestFields,
    refundRequestValues(refundContext.contractVersion,refundReview),
   ));
  }
  if(code==='EquipmentRequestDetail_IT'&&hasHandoverLearner&&can('AssetHandover')&&
   (handoverAccepted&&!replacementBlocked||record.status==='DELIVERED'))actionButtons.push(<EquipmentHandoverDownload key={record.id} id={record.id} disabled={saving} onLogout={onLogout}/>);
  if(related.replacementIncident&&can('AssetIncidentDetail'))addButton('replacement-incident','Xem hồ sơ thiệt hại',()=>go('AssetIncidentDetail',related.replacementIncident.id));
  if(code==='AssetIncidentDetail'&&data.canWrite&&!record.approvalReference&&!record.replacementRequestId)addButton('incident','Lưu đánh giá kỹ thuật',()=>openAction('save','Đánh giá kỹ thuật thiết bị',[...(!record.loanId?[{key:'loanId',label:'Biên bản bàn giao liên quan',type:'select',source:'loans'}]:[]),...actionForms.incident]));
  if(code==='AssetIncidentDetail'&&record.loanId&&user.role==='IT_SUPPORT'&&can('ListAssetDetail'))addButton('return-detail','Mở hồ sơ trả thiết bị',()=>go('ListAssetDetail',record.loanId));
  if(code==='AssetIncidentDetail'&&can('AssetIncidentDetail_Accountant'))addButton('finance','Mở quyết toán tài chính',()=>go('AssetIncidentDetail_Accountant',id));
  if(code==='AssetIncidentDetail_Accountant'&&data.canWrite&&!record.settledAt&&record.status!=='RESOLVED'){
   if(!record.replacementRequestId)addButton('settle','Ghi nhận quyết toán',()=>openAction('settle','Quyết toán bồi thường'));
   else if(record.replacementPaymentRequired){
    if(can('ListPayment'))addButton('review-compensation','Mở danh sách đối chiếu bill',()=>go('ListPayment'));
   }else if(!record.approvalReference){
    const limit=Math.min(Number(record.compensationDue),Number(related.availableDeposit??0));
    const fixedDeduction=record.damagePercent!=null;
    const fields=[{...actionForms.settle[0],label:'Khoản khấu trừ tiền cọc (đ)',max:limit,readOnly:fixedDeduction},actionForms.settle[1]];
    addButton('settle','Xác nhận khấu trừ cọc',()=>openAction('settle','Xác nhận khấu trừ tiền cọc',fields,{
     settlementMethod:'DEPOSIT',approvedAmount:fixedDeduction?limit:record.compensationDue<=limit?record.compensationDue:'',
    }));
   }
  }
 }
 function exportCsv(){const rows=data.items||[],keys=[...new Set(rows.flatMap(Object.keys))].filter(key=>labels[key]);const quote=value=>'"'+String(/^[=+@\-\t\r]/.test(String(value??''))?'\''+value:value??'').replaceAll('"','""')+'"';const lines=[keys.map(key=>quote(labels[key])).join(','),...rows.map(row=>keys.map(key=>quote(display(row[key],key))).join(','))];const link=document.createElement('a'),url=URL.createObjectURL(new Blob(['\ufeff'+lines.join('\r\n')],{type:'text/csv;charset=utf-8'}));link.href=url;link.download=code+'.csv';link.click();setTimeout(()=>URL.revokeObjectURL(url),1000);}
 const consultationClosed=data?.resource==='admissions'&&!canRecordConsultation(record?.status);
 const isDepositRefund=code==='DepositRefund',refundPreference=related.refundPreference;
 const refundMethod=Number(refundContext.refundAmount)>0?(refundPreference?.paymentMethod||'TRANSFER'):'NONE';
 const confirmingDeposit=action?.key==='confirm-deposit-refund';
 const formFields=forms[code];
 const showForm=Boolean(!isDepositRefund&&formFields&&(record||newForms.has(code))&&data?.canWrite&&!(code==='AdmissionConsultation'&&consultationClosed));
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
 return <AdminPage title={recoveryTabs?equipmentRecoveryTitle:screenTitle(code,user)} description={code==='ClassGradebook'&&!id?'Chọn lớp để mở bảng điểm.':spec.description} eyebrow={dashboardRoles[user.role]?.category} code={code}>
  {!showForm&&<AdminMessage error={action||draftDialog?'':error} notice={notice}/>}
  {code==='Attendance_Correction'&&data?.attendanceRestriction&&<p className="admin-message" role="status">{data.attendanceRestriction}</p>}
  {!id&&listNavigation}
  {recoveryTabs&&<EquipmentRecoveryNavigation activeCode={code} user={user} functions={functions} onNavigate={onNavigate}/>}
  {consultationClosed&&code==='AdmissionConsultation'&&<p className="admin-message">{record?.status==='NOT_PROCEEDING'?'Hồ sơ này đã Không tiếp tục đăng ký và đã kết thúc tư vấn. Khi học viên có nhu cầu trở lại, hãy nhập một hồ sơ đăng ký mới.':'Hồ sơ đã gửi và đã kết thúc tư vấn. Mở chi tiết đăng ký để bổ sung hoặc chỉnh sửa bộ hồ sơ.'}</p>}
  {code==='PaymentDetail_Duplicate'&&record&&<p className="admin-message">Đây là bản ghi giao dịch gốc đã được tiếp nhận. Kiểm tra trạng thái tại đây; không ghi nhận khoản thu thứ hai.</p>}
  {loading&&!(code==='ClassGradebook'&&record)&&!(!id&&Array.isArray(data?.items))?<AdminLoading/>:!data?<AdminLoading error={error} onRetry={()=>setRevision(v=>v+1)}/>:<>
   {code==='StudentRetake'?(record?<StudentRetakeOffer
    record={record} classes={related.classes} canRegister={data.canWrite} canPay={can('TuitionDetail_Student')}
    busy={saving} errors={fieldErrors} onRegister={values=>mutate(values,null,'register')}
    onPay={contractId=>go('TuitionDetail_Student',contractId)} onBack={()=>go('StudentRetake')}
   />:<StudentRetakeList offers={data.items||[]} onOpen={offer=>go('StudentRetake',offer)}/>):isDepositRefund&&record?<>
    <DepositSettlementOverview record={record} context={refundContext} review={refundReview} preference={refundPreference} settlement={depositSettlement} busy={saving}
     onConfirm={data.canWrite?()=>openAction('confirm-deposit-refund',refundConfirmationLabel,refundSettlementFields(refundMethod),{
      bankReference:'',evidence:'',recipientVerified:false,
     }):undefined}>
     {['loans','incidents','settlements'].filter(name=>related[name]?.length).map(name=><RelatedTable key={name} rows={related[name]} title={sectionNames[name]} onOpen={openRelated(name)}/>)}
    </DepositSettlementOverview>
    <button type="button" className="admin-secondary" onClick={back} disabled={saving}><ArrowLeft size={14}/>Quay lại</button>
   </>:showForm?editor
   :isReport?<section className="admin-card screen-report"><div className="screen-toolbar"><label>Từ ngày<input type="date" value={filter.from||data.from} onChange={e=>setFilter(current=>({...current,from:e.target.value}))}/></label><label>Đến ngày<input type="date" value={filter.to||data.to} onChange={e=>setFilter(current=>({...current,to:e.target.value}))}/></label><button type="button" onClick={exportCsv}><Download size={14}/>Xuất CSV</button></div><div className="screen-report-chart">{data.items.map((row,index)=><div key={index}><span>{display(row.name)} · {display(row.status)}</span><meter min="0" max={Math.max(...data.items.map(item=>Number(item.count)),1)} value={Number(row.count)}/><strong>{Number(row.count).toLocaleString('vi-VN')}</strong></div>)}</div><RelatedTable rows={data.items} title="Số liệu trong kỳ"/></section>
   :list&&code==='StudentResults'?<StudentGradeTable data={data} onPage={page=>setFilter(current=>({...current,page}))}/>
   :list?<>
    {code==='ListPayment'&&user.role==='ACCOUNTANT'&&<StudentPaymentReview canReview={can('PaymentDetail')} onLogout={onLogout} onUpdated={paymentUpdated}/>}
    {data.stats?.length===4?<AdminStats labels={data.stats.map(metric=>metric.label)} values={data.stats.map(metric=>metric.value)}/>:
     code!=='ListTrainingContract'&&<div className="screen-count"><ShieldCheck size={15}/>{data.total} bản ghi trong phạm vi truy cập</div>}
    <section className="admin-card admin-list-card"><header className="admin-card-heading"><div><h2>{contractListTitle}</h2><p>Tìm kiếm, lọc và mở hồ sơ theo phân công.</p></div><div className="screen-actions">{code==='ListAdmissionApplication'&&data.canImport&&<AdmissionExcelImport disabled={search!==filter.q} onLogout={onLogout} onError={setError} onImported={handleAdmissionImported}/>}{!contractTab&&spec.action&&can(spec.action[1])&&<button type="button" onClick={()=>go(spec.action[1])}><Plus size={15}/>{spec.action[0]}</button>}{code==='ListPayment'&&data.canWrite&&<button type="button" onClick={()=>openAction('import','Tiếp nhận chứng từ giao dịch ngân hàng')}><Plus size={15}/>Tiếp nhận giao dịch</button>}{code==='ListAssetIncident'&&data.canWrite&&<button type="button" onClick={()=>openAction('create','Ghi nhận sự cố',[{key:'assetId',label:'Thiết bị',type:'select',source:'assets',required:true},{key:'loanId',label:'Biên bản bàn giao liên quan',type:'select',source:'loans'},...actionForms.incident])}><Plus size={15}/>Ghi nhận sự cố</button>}{code==='ListNotification'&&can('SendNotification')&&<button type="button" onClick={()=>go('SendNotification')}><Plus size={15}/>Gửi thông báo</button>}{code==='TimeTable_Manager'&&can('TimeTable_EditSession')&&<button type="button" onClick={()=>go('TimeTable_EditSession')}><Plus size={15}/>Thêm buổi học</button>}</div></header>
    <div className={"screen-toolbar"+(code==='ListClass'?' class-plan-toolbar':'')}><label className="screen-search"><Search size={16}/><input aria-label="Tìm kiếm hồ sơ" type="search" placeholder="Tìm theo mã, tên hoặc nội dung liên quan…" maxLength={200} value={search} onChange={e=>setSearch(e.target.value)}/></label>{code==='ListClass'&&<select aria-label="Năm kế hoạch" value={filter.year} onChange={event=>setFilter(current=>({...current,year:event.target.value,page:0}))}><option value="">Tất cả năm kế hoạch</option>{(options.planYears||[]).map(year=><option key={year} value={year}>{year}</option>)}</select>}{!['grades','sessions'].includes(data.resource)&&<select aria-label="Lọc trạng thái" value={filter.status} onChange={e=>setFilter(current=>({...current,status:e.target.value,page:0}))}>{contractTab!=='active'&&<option value="">Tất cả trạng thái</option>}{listStatuses.map(key=><option key={key} value={key}>{statusLabel(key,data.resource)}</option>)}</select>}</div>
    {spec.kind==='timetable'?<Timetable rows={data.items} from={filter.from} onWeek={value=>setFilter(current=>({...current,...weekRange(value),page:0}))} onOpen={openRow}/>
     :canSendDrafts||canManageDrafts?<ContractDraftList rows={data.items||[]} canSend={canSendDrafts} canDelete={canManageDrafts} canOpen={can('TrainingContractDetail')}
      selection={draftSelection} busy={saving} renderStatus={status=><Badge value={status}/>} onOpen={openRow}
      onEdit={canManageDrafts?row=>go('EditTrainingContract',row.id):undefined}
      onSend={row=>openDraftDialog('send',[row])} onDelete={row=>openDraftDialog('delete',[row])}
      onBatch={()=>openDraftDialog('batch',[...draftSelection.values()])} onSelect={(rows,checked)=>setDraftSelection(current=>changeDraftSelection(current,rows,checked))}
      onClear={()=>setDraftSelection(new Map())}/>
     :<div className="admin-table-scroll"><table className="admin-table"><thead><tr>{listColumns.map(key=><th key={key}>{labels[key]}</th>)}<th>Thao tác</th></tr></thead><tbody>{data.items?.map(row=><tr key={row.id}>{listColumns.map(key=><td key={key}>{listCell(row,key,data.resource)}</td>)}<td>{targetFor(row)&&can(targetFor(row))?<button type="button" className="admin-text-button" onClick={()=>openRow(row)}>{rowActionLabel(row)}<ArrowUpRight size={13}/></button>:<span className="admin-muted">Chỉ xem</span>}</td></tr>)}</tbody></table></div>}
    {!data.items?.length&&<div className="admin-empty">Chưa có dữ liệu phù hợp. Các bản ghi sẽ xuất hiện khi được cập nhật vào hệ thống.</div>}
    <AdminPagination page={data.page||0} total={data.total||0} size={25} totalPages={data.totalPages||0} onPage={page=>setFilter(current=>({...current,page}))}/></section>
   </>:record?<>
    {data.resource==='students'?<StudentProfileHeader record={record} badge={<Badge value={record.status} resource="students"/>}/>:
    <section className="admin-card screen-summary"><div><span>{spec.fe}</span><h2>{record.name||record.fullName||record.title||record.code||record.studentName||spec.title}</h2><p>{record.code||record.classCode||record.contractCode||''}</p></div>{data.resource==='admissions'?<AdmissionBadges record={record}/>:(record.status||record.state||record.returnStatus)&&<Badge value={data.resource==='requests'?equipmentRequestDisplayStatus(record):record.state||record.returnOutcome||record.returnStatus||record.status} resource={data.resource}/>}</section>}
    {code==='TuitionDetail_Student'&&user.role==='STUDENT'&&<StudentContractPayment key={record.id} contractId={record.id} user={user} onLogout={onLogout} onUpdated={paymentUpdated}/>}
    {code==='ClassAttendance'?<Attendance record={record} related={related} editable={data.canWrite} restriction={data.attendanceRestriction} onBack={back} onSave={(values,clear)=>mutate(values,clear,'save')} busy={saving} onCorrection={student=>{const params=attendanceDetailSearch(new URLSearchParams(window.location.search));params.set('studentId',student);onNavigate(screenPath('Attendance_Correction',id)+'?'+params);}} canCorrect={can('Attendance_Correction')}
     onFaceScan={data.canWrite&&can('FaceAttendance')?()=>{const params=attendanceDetailSearch(new URLSearchParams(window.location.search)).toString();onNavigate(screenPath('FaceAttendance',id)+(params?'?'+params:''));}:undefined}
     showCode={data.canWrite&&user.role==='LECTURER'} onReload={()=>setRevision(current=>current+1)} onLogout={onLogout}/>
    :code==='ClassGradebook'?<Gradebook key={record.id} record={record} related={related} editable={data.canWrite&&editableClass(record)} busy={saving||loading||gradebookRefreshPending} onBack={back}
     onReload={!loading&&error&&(gradebookRefreshPending||failureCode==='CONFLICT')?()=>setRevision(current=>current+1):undefined}
     onSave={(values,clear,operation)=>mutate(values,clear,operation)}/>
    :<div className="screen-detail-grid"><section className="admin-card screen-detail">{data.resource==='students'?<StudentProfileSections record={record}/>:<><h2>Thông tin hồ sơ</h2><Facts record={data.resource==='admissions'?{...record,enrollmentCourse:record.enrollmentCourse||'Chưa chọn'}:record} showManager={data.resource!=='classes'} hideStorageLocation={data.resource==='assets'}/></>}{code==='ListAdmissionApplicationDetail'&&<p className="admin-muted">{record.forwardedAt?'Khóa học đăng ký đã chốt khi chuyển hồ sơ sang học vụ.':'Có thể chọn và thay đổi khóa học đăng ký đến khi chuyển hồ sơ sang học vụ.'}</p>}{record.content&&<p className="screen-body">{record.content}</p>}{!editingProfile&&<ProfileDocuments documents={related.documents||[]} legacyEvidence={record.profileEvidence} showCompleteness={Boolean(record.documentStatus)}/>}
     {code==='ListAdmissionApplicationDetail'&&(data.canSubmitProfile||(data.canEditProfile&&editingProfile))&&<AdmissionDocumentUpload key={record.id+':'+editingProfile} record={record} busy={saving} errors={fieldErrors} error={error} onLogout={onLogout} editing={editingProfile} initialDocuments={editingProfile?related.documents||[]:[]} onCancel={()=>setEditingProfile(false)} onSave={(values,clear)=>mutate(values,()=>{clear();setEditingProfile(false);},editingProfile?'update-profile':'submit-profile')}/>}
     {related.previousLoan&&<p>Thiết bị cũ <strong>{related.previousLoan.assetCode} · {related.previousLoan.assetName}</strong>{related.previousLoan.returnOutcome&&' · '+display(related.previousLoan.returnOutcome)}</p>}
     {related.replacementIncident?.damagePercent!=null&&<p>Thiệt hại đã xác nhận <strong>{related.replacementIncident.damagePercent}%</strong> · {related.replacementIncident.replacementPaymentRequired?'Bồi thường':'Khấu trừ đề xuất'} <strong>{display(related.replacementIncident.compensationDue,'compensationDue')}</strong></p>}
     {related.replacementIncident?.replacementPaymentRequired&&<p className="admin-message">{compensationPending?'Chờ kế toán xác nhận đã nhận đủ tiền bồi thường để tiếp nhận và bàn giao thiết bị mới.':'Kế toán đã xác nhận đủ tiền bồi thường.'}</p>}
     {compensationPending&&!related.replacementIncident&&<p className="admin-message">Học viên còn khoản bồi thường chưa được kế toán xác nhận.</p>}
     {code==='AssetIncidentDetail'&&record.studentEmailStatus&&<p>Thông báo cho học viên qua email · <strong>{compensationMailLabels[record.studentEmailStatus]}</strong></p>}
     {['AssetIncidentDetail_Accountant','AssetIncidentDetail'].includes(code)&&record.replacementPaymentRequired&&<p className="admin-message">{record.settledAt
      ?'Kế toán đã đối chiếu và xác nhận đã nhận đủ tiền bồi thường.'
      :'Học viên cần chuyển khoản bồi thường và gửi bill để kế toán đối chiếu.'}</p>}
     {code==='AssetIncidentDetail_Accountant'&&!record.replacementRequestId&&record.status==='RESOLVED'&&<p className="admin-message">{Number(record.approvedAmount||0)===0
      ?'Đã quyết toán: không phát sinh tiền bồi thường.'
      :record.settledAt?'Đã quyết toán: học viên đã chuyển khoản '+display(record.approvedAmount,'approvedAmount')+'.'
       :'Đã ghi nhận quyết toán: '+display(record.approvedAmount,'approvedAmount')+' trừ vào tiền cọc, áp dụng khi kế toán quyết toán tiền cọc.'} Quá trình trả thiết bị của học viên đã hoàn tất.</p>}
     {code==='AssetIncidentDetail_Accountant'&&!record.replacementRequestId&&record.status!=='RESOLVED'&&record.approvalReference&&!record.settledAt&&<p className="admin-message">Khoản duyệt đã được lưu nhưng chưa ghi nhận quyết toán. Bấm “Ghi nhận quyết toán” để hoàn tất quá trình trả thiết bị và gửi email cho học viên.</p>}
     {code==='AssetIncidentDetail_Accountant'&&related.settlementMail&&<p>Email thông báo quyết toán cho học viên · <strong>{compensationMailLabels[related.settlementMail.status]}</strong></p>}
     {code==='AssetIncidentDetail_Accountant'&&record.replacementRequestId&&!record.replacementPaymentRequired&&<p className="admin-message">{record.approvalReference
      ?'Kế toán đã xác nhận khoản khấu trừ khi quyết toán tiền cọc.'
      :'Số dư cọc có thể khấu trừ: '+display(related.availableDeposit,'approvedAmount')}</p>}
     {code==='TrainingContractDetail'&&<ContractSigningDetails record={record} onLogout={onLogout} disabled={saving}/>}
     {isEquipmentReturn&&record.returnedAt&&related.refundContext&&user.role==='IT_SUPPORT'&&<RefundReview context={refundContext} review={refundReview} showStatus/>}
     {Object.entries(related).filter(([name,rows])=>Array.isArray(rows)&&!['conditions','unassignedStudents','documents','refundReview'].includes(name)&&!(code==='ClassDetail'&&name==='sessions')&&!(data.resource==='sessions'&&name==='attendance')).map(([name,rows])=><RelatedTable key={name} rows={rows} title={sectionNames[name]||name} onOpen={openRelated(name)}/>)}
     {code==='ClassDetail'&&user.role==='MANAGER'&&data.canWrite&&['PLANNED','ACTIVE'].includes(record.status)&&<ClassEnrollment record={record} students={related.unassignedStudents||[]} busy={saving} error={fieldErrors.students} onSave={(values,clear)=>mutate(values,clear,'add-students')} onReload={()=>{setFieldErrors({});setRevision(current=>current+1);}}/>}
     {code==='ClassDetail'&&<ClassSchedule record={record} sessions={related.sessions||[]} canEdit={can('TimeTable_EditSession')} busy={saving} onAdd={()=>openClassSession()} onEdit={openClassSession}/>}
    </section><aside className="admin-card screen-side-actions"><h2>Thao tác hồ sơ</h2>
    {equipmentInventory&&<div className="equipment-request-stock">
     <p role="status">{equipmentInventory.hasType
      ?<>Tồn kho có thể cấp <strong>{equipmentInventory.available}</strong> · Yêu cầu <strong>{equipmentInventory.required}</strong></>
      :'Yêu cầu cũ chưa chọn loại thiết bị. Giảng viên cần gửi lại yêu cầu.'}</p>
     {equipmentInventory.automaticRejectionReason&&<p className="field-error">{equipmentInventory.automaticRejectionReason}</p>}
     <button type="button" className="admin-text-button" disabled={saving} onClick={()=>setRevision(current=>current+1)}>Kiểm tra lại tồn kho</button>
    </div>}
    {data.canExportContract===true&&<ContractPdfActions key={record.id} record={record} metadata={options.contractTemplate} disabled={saving} onLogout={onLogout} onEdit={canSendContract(record)&&can('EditTrainingContract')?()=>go('EditTrainingContract',record.id):undefined}/>}{actionButtons}{related.conditions&&<ClosureConditions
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
   onSave={(values,clear)=>confirmingDeposit?mutate(refundSettlementPayload(values),clear):
    mutate(action.key==='request-refund'?refundRequestPayload(values):values,clear,action.key)}
   onClose={()=>{setAction(null);setError('');}}>
   {confirmingDeposit&&<p className="admin-muted">{record.studentName} · Hợp đồng {record.code}<br/>
    Số tiền hoàn <strong>{displayRefundMoney(refundContext.refundAmount)}</strong></p>}
  </ActionEditor>}
  {draftDialog&&<ContractDraftDialog operation={draftDialog} busy={saving} error={error} errors={fieldErrors} onSave={saveDraftAction}
   onClose={()=>{setDraftDialog(null);setError('');}}/>}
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
