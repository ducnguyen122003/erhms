import catalog from './catalog.json' with {type:'json'};
import {incidentRequestLabels} from './equipmentReplacement.js';

export const screens=Object.fromEntries(catalog.map(screen=>[screen.code,screen]));
const legacy={ListUser:'/admin/users',RolePermission:'/admin/permissions',SystemConfiguration:'/admin/settings',SystemAuditLog:'/admin/audit-logs',UserProfile:'/profile',ChangePassword:'/screens/ChangePassword'};
const dashboards={Dashboard_Admin:'admin',Dashboard_Lecturer:'lecturer',Dashboard_Student:'student',Dashboard_Accountant:'accountant',Dashboard_IT_Support:'it-support',Dashboard_Student_Manager:'manager',Dashboard_Admissions:'hr'};
export function screenPath(code,id){
 if(legacy[code])return legacy[code];
 if(code==='EditUser')return id?'/admin/users/'+id+'/edit':'/admin/users/new';
 if(code==='UserProfile_AdminView')return id?'/admin/users/'+id+'/view':'/admin/users';
 if(dashboards[code])return '/dashboard/'+dashboards[code];
 if(['Login','ForgetPassword','ForgetPassword_Sent','ResetPassword'].includes(code))return '/login';
 return (screens[code]?.public?'/public/':'/screens/')+code+(id?'/'+encodeURIComponent(id):'');
}
export function screenRoute(path){
 const match=/^\/screens\/([A-Za-z0-9_]+)(?:\/([1-9][0-9]*|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}))?$/.exec(path);
 if(match?.[2]&&['InitialEquipmentRequests','ListOtherEquipmentRequests_IT','EquipmentHandoverDashboard'].includes(match[1]))return null;
 return match&&screens[match[1]]&&!screens[match[1]].public?{screen:screens[match[1]],id:match[2]||null}:null;
}
export function canScreen(code,user,functions=[]){
 const s=screens[code];
 if(code==='InitialEquipmentRequests'&&!functions.includes('AddEquipmentRequest'))return false;
 return Boolean(s&&(s.public||(s.roles.includes(user?.role)&&functions.includes(s.functionCode))));
}
export function screenTitle(code,user){return code==='ClassGradebook'&&user?.role==='LECTURER'?'Nhập điểm':screens[code]?.title;}
export function equipmentRequestFolderPath(folder,params=new URLSearchParams()){
 const handover=folder!=='unassigned'&&params.get('equipmentView')==='handover';
 const list=screenPath(handover?'EquipmentHandoverDashboard':'ListEquipmentRequest_IT');
 if(folder!=='unassigned'&&!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(folder||''))return list;
 const query=new URLSearchParams({folder:folder.toLowerCase()});
 if(handover){
  query.set('equipmentView','handover');
  const stage=params.get('equipmentStage'),search=(params.get('equipmentSearch')||'').trim().slice(0,200);
  const page=params.get('equipmentPage'),learner=params.get('equipmentLearner');
  if(['HANDOVER','DELIVERED','ALL'].includes(stage))query.set('equipmentStage',stage);
  if(search)query.set('equipmentSearch',search);
  if(/^[1-9][0-9]{0,5}$/.test(page)&&Number(page)<=100000)query.set('equipmentPage',page);
  if(/^[1-9][0-9]{0,18}$/.test(learner))query.set('equipmentLearner',learner);
 }
 return list+'?'+query;
}
export const otherEquipmentTypes={SUPPLEMENT:'Cấp bổ sung',...incidentRequestLabels,REPLACEMENT:'Thay thế',LEGACY:'Chưa phân loại'};
export const equipmentRequestStatuses={NEW:'Chờ tiếp nhận',PREPARING:'Đã tiếp nhận',READY:'Sẵn sàng bàn giao',DELIVERED:'Đã bàn giao',REJECTED:'Từ chối'};
export const otherEquipmentStatuses={...equipmentRequestStatuses,COMPENSATION_PAYMENT_PENDING:'Chờ thanh toán bồi thường'};
export function otherEquipmentFilters(params){
 const status=params.get('equipmentStatus'),type=params.get('equipmentType');
 return {q:(params.get('equipmentSearch')||'').trim().slice(0,200),page:studentAccountPage(params.get('equipmentPage')),
  status:Object.hasOwn(otherEquipmentStatuses,status)?status:'',type:Object.hasOwn(otherEquipmentTypes,type)?type:''};
}
export function otherEquipmentPath(params=new URLSearchParams()){
 const {q,page,status,type}=otherEquipmentFilters(params);
 const query=new URLSearchParams({equipmentView:'other'});
 if(q)query.set('equipmentSearch',q);
 if(page)query.set('equipmentPage',page);
 if(status)query.set('equipmentStatus',status);
 if(type)query.set('equipmentType',type);
 return screenPath('ListOtherEquipmentRequests_IT')+'?'+query;
}
export function studentAccountPage(value) {
 return /^[1-9][0-9]{0,5}$/.test(value) && Number(value)<=100000 ? Number(value) : 0;
}
export function contractPreparationPath(search='',page=0) {
 const query=new URLSearchParams({tab:'preparation'});
 const term=search.trim().slice(0,200);
 if(term)query.set('q',term);
 if(studentAccountPage(page))query.set('page',page);
 return screenPath('ListTrainingContract')+'?'+query;
}
export function contractPreparationReturnPath(params) {
 return params.get('returnContractQueue')==='1'
  ?contractPreparationPath(params.get('returnQuery')||'',params.get('returnPage')):null;
}
export function contractQueueReturnPath(params,previousHref) {
 const path = screenPath('ListStudentAccount');
 const returnStage = params.get('returnStage');
 const explicit = ['ALL','NEEDS_CONTRACT'].includes(returnStage);
 if (!explicit && previousHref?.split(/[?#]/,1)[0] !== path) return null;
 const previous = explicit ? null : new URL(previousHref,'https://workspace.invalid').searchParams;
 const query = new URLSearchParams();
 if ((explicit ? returnStage : previous.get('stage')) === 'NEEDS_CONTRACT') query.set('stage','NEEDS_CONTRACT');
 const search = ((explicit ? params.get('returnQuery') : previous.get('q')) || '').trim().slice(0,200);
 const page = studentAccountPage(explicit ? params.get('returnPage') : previous.get('page'));
 if (search) query.set('q',search);
 if (page) query.set('page',page);
 return query.size ? path+'?'+query : path;
}
const menu={
 ADMIN:['CourseSchedules','TimeTable_Manager','ListClassroom','Reports_Admin'],
 HR:['ListAdmissionApplication','ListAdmissionEnrollment','AdmissionContractSigning','FaceEnrollment','Reports_Admissions'],
 MANAGER:['ListTrainingContract','ListStudentAccount','ListStudent','ListClass','AutoAssignmentReview','TimeTable_Manager','ListAttendance','AttendanceReport','PaymentStatus_Admissions','ListAssetRecovery','ListTrainingClosure','Reports_Student_Manager'],
 LECTURER:['ListClass_Lecturer','TimeTable_Lecturer','ListAttendance','FaceAttendance','AttendanceReport','ClassGradebook','ListEquipmentRequest','Reports_Lecturer'],
 STUDENT:['StudentProfileDetail_Student','TimeTable_Student','StudentCheckIn','StudentResults','StudentCertificates','TuitionDetail_Student','StudentDepositRefund','StudentAssets'],
 ACCOUNTANT:['ListPayment','ListTuitionManagement','DepositList','ListTrainingContract','ListAssetIncident','ListAssetRecovery','ListTrainingClosure','Reports_Accountant'],
 IT_SUPPORT:['ListAsset','ListEquipmentRequest_IT','EquipmentHandoverDashboard','ListAssetRecovery','ListAssetIncident','ListTrainingClosure','Reports_IT_Support']
};
export const equipmentRecoveryTitle='Thu hồi & sự cố thiết bị';
export function hasEquipmentRecoveryTabs(user,functions){
 return user?.role==='IT_SUPPORT'&&['ListAssetRecovery','ListAssetIncident'].every(code=>canScreen(code,user,functions));
}
export function screenNavigation(user,functions){
 const recoveryTabs=hasEquipmentRecoveryTabs(user,functions);
 return (menu[user?.role]||[])
  .filter(code=>canScreen(code,user,functions)&&!(recoveryTabs&&code==='ListAssetIncident'))
  .map(code=>({code,label:recoveryTabs&&code==='ListAssetRecovery'?equipmentRecoveryTitle:screenTitle(code,user),path:screenPath(code),fe:screens[code].fe}));
}
export function dashboardLink(user,detail,functions){
 const panels={ADMIN:{activity:'SystemAuditLog'},LECTURER:{schedule:'TimeTable_Lecturer',classes:'ClassDetail_Lecturer'},STUDENT:{schedule:'TimeTable_Student',grades:'StudentResults',equipment:'StudentAssetReceipt',loans:'StudentAssetReceipt',payments:'TuitionDetail_Student'},ACCOUNTANT:{transactions:'PaymentDetail',payments:'TuitionDetail'},IT_SUPPORT:{requests:'EquipmentRequestDetail_IT',loans:'ListAssetDetail'},MANAGER:{assignments:'AutoAssignmentDetail',attention:'ListStudent',contracts:'TrainingContractDetail'},HR:{registrations:'ListAdmissionApplicationDetail'}};
 const tasks={ADMIN:{disabled:'ListUser',locked:'ListUser',roles:'RolePermission'},LECTURER:{today:'TimeTable_Lecturer',attendance:'ListAttendance',grades:'ClassGradebook',requests:'ListEquipmentRequest'},STUDENT:{attendance:'StudentAttendance',grades:'StudentResults',tuition:'TuitionDetail_Student',equipment:'StudentAssets'},ACCOUNTANT:{pending:'ListPayment',mismatch:'ListPayment',refunds:'DepositList',compensation:'ListAssetIncident'},IT_SUPPORT:{pending:'ListEquipmentRequest_IT',otherRequests:'ListOtherEquipmentRequests_IT',handovers:'EquipmentHandoverDashboard',returns:'ListAssetRecovery',incidents:'ListAssetIncident'},MANAGER:{drafts:'ListTrainingContract',assignments:'AutoAssignmentReview',conflicts:'TimeTable_Manager',incomplete:'ListTrainingClosure',withdrawn:'ListTrainingClosure'},HR:{appointments:'ListAdmissionApplication',contacted:'ListAdmissionApplication',contracted:'ListAdmissionEnrollment',fresh:'ListAdmissionApplication',payments:'ListAdmissionEnrollment'}};
 const code=detail.taskKey?tasks[user.role]?.[detail.taskKey]:panels[user.role]?.[detail.panelKey];if(!code||!canScreen(code,user,functions))return null;
 const key=!detail.taskKey&&!['list','notifications','report','results','student_attendance'].includes(screens[code]?.kind)?detail.row?.id:null;
 return screenPath(code,key);
}
