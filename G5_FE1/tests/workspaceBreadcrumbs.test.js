import test from 'node:test';
import assert from 'node:assert/strict';
import {equipmentRequestFolderPath,otherEquipmentPath,screens} from '../src/screens/access.js';
import {rolesById,dashboardPath} from '../src/roles.js';
import {breadcrumbHome,breadcrumbLocation,initialBreadcrumbTrail,restoreBreadcrumbTrail,updateBreadcrumbTrail} from '../src/workspaceBreadcrumbs.js';

const record='b1204aa1-2e67-4ec9-a705-6e686890a8a2',other='b1204aa1-2e67-4ec9-a705-6e686890a8a3';
const actor=role=>({id:42,roleId:Number(Object.keys(rolesById).find(id=>rolesById[id]===role)),role});
const grants=role=>[...new Set(Object.values(screens).filter(screen=>!screen.public&&screen.roles.includes(role)).map(screen=>screen.functionCode))];
const paths=trail=>trail.map(item=>item.href);
const manager=actor('MANAGER'),hr=actor('HR'),admin=actor('ADMIN');

test('all active roles get their own permitted dashboard and notification ancestors',()=>{
 for(const role of Object.values(rolesById)){
  const user=actor(role),functions=grants(role),target='/screens/ViewNotification/'+record;
  assert.equal(breadcrumbHome(user,functions),dashboardPath(user));
  assert.deepEqual(paths(initialBreadcrumbTrail(target,user,functions)),[dashboardPath(user),'/screens/ListNotification',target],role);
 }
});
test('lecturer gradebooks return to the grade entry class list',()=>{
 const teacher=actor('LECTURER'),functions=grants('LECTURER'),list='/screens/ClassGradebook',detail=list+'/'+record;
 const trail=initialBreadcrumbTrail(detail,teacher,functions);
 assert.deepEqual(paths(trail),['/dashboard/lecturer',list,detail]);
 assert.deepEqual(trail.map(item=>item.label),['Dashboard','Nhập điểm','Bảng điểm lớp']);
 assert.deepEqual(paths(updateBreadcrumbTrail(trail,list,teacher,functions)),['/dashboard/lecturer',list]);
});

test('an enrolled learner page retains its exact class in the breadcrumb',()=>{
 const target='/screens/ClassLearnerDetail/42?classId='+record;
 assert.deepEqual(paths(initialBreadcrumbTrail(target,manager,grants('MANAGER'))),
  ['/dashboard/manager','/screens/ListClassProgress','/screens/ClassProgressDetail/'+record,target]);
 const invalid='/screens/ClassLearnerDetail/42?classId=12';
 assert.deepEqual(paths(initialBreadcrumbTrail(invalid,manager,grants('MANAGER'))),
  ['/dashboard/manager','/screens/ListClassProgress',invalid]);
});

test('the initial equipment screen has the request list as its breadcrumb parent',()=>{
 const user=actor('LECTURER'),functions=grants(user.role);
 const list='/screens/ListEquipmentRequest',initial='/screens/InitialEquipmentRequests';
 const trail=initialBreadcrumbTrail(initial,user,functions);
 assert.deepEqual(paths(trail),['/dashboard/lecturer',list,initial]);
 assert.deepEqual(paths(updateBreadcrumbTrail(trail,list,user,functions)),['/dashboard/lecturer',list]);
});

test('IT can reach the recovery tab from an incident breadcrumb',()=>{
 const user=actor('IT_SUPPORT'),detail='/screens/AssetIncidentDetail/'+record;
 const incidents='/screens/ListAssetIncident',recovery='/screens/ListAssetRecovery';
 assert.deepEqual(paths(initialBreadcrumbTrail(detail,user,grants(user.role))),[dashboardPath(user),recovery,incidents,detail]);
 const incidentOnly=['DASHBOARD','ListAssetIncident','AssetIncidentDetail'];
 assert.deepEqual(paths(initialBreadcrumbTrail(detail,user,incidentOnly)),[dashboardPath(user),incidents,detail]);
});

test('admin account list, detail and edit have precise clickable parents and retain list queries',()=>{
 const functions=grants('ADMIN'),list='/admin/users?status=ACTIVE#results',detail='/admin/users/51/view',edit='/admin/users/51/edit';
 let trail=initialBreadcrumbTrail('/dashboard/admin',admin,functions);
 for(const path of [list,detail,edit])trail=updateBreadcrumbTrail(trail,path,admin,functions);
 assert.deepEqual(paths(trail),['/dashboard/admin',list,detail,edit]);
 assert.deepEqual(trail.map(item=>item.label),['Dashboard','Tài khoản','Chi tiết tài khoản','Chỉnh sửa tài khoản']);
 assert.deepEqual(paths(updateBreadcrumbTrail(trail,list,admin,functions,{trailIndex:1})),['/dashboard/admin',list]);
 assert.deepEqual(paths(initialBreadcrumbTrail(edit,admin,functions)),['/dashboard/admin','/admin/users',detail,edit]);
});

test('workspace shortcuts start a new branch and notifications retain the archive as their parent',()=>{
 const functions=grants('HR'),detail='/screens/ListAdmissionApplicationDetail/'+record;
 const previous=initialBreadcrumbTrail(detail,hr,functions);
 assert.deepEqual(paths(updateBreadcrumbTrail(previous,'/screens/ListNotification',hr,functions)),['/dashboard/hr','/screens/ListNotification']);
 const notification='/screens/ViewNotification/'+other,archive='/screens/ListNotification?q=lich';
 assert.deepEqual(paths(updateBreadcrumbTrail(previous,notification,hr,functions)),['/dashboard/hr','/screens/ListNotification',notification]);
 const fromArchive=initialBreadcrumbTrail(archive,hr,functions);
 assert.deepEqual(paths(updateBreadcrumbTrail(fromArchive,notification,hr,functions)),['/dashboard/hr',archive,notification]);
 assert.deepEqual(paths(updateBreadcrumbTrail(previous,'/profile',hr,functions)),['/dashboard/hr','/profile']);
});

test('admission appointment documents and follow-up counselling retain their source queue on reload',()=>{
 const functions=grants('HR');
 const appointments='/screens/ListAdmissionApplication?tab=appointments';
 const documents='/screens/ListAdmissionApplicationDetail/'+record+'?tab=appointments&view=documents';
 const fromAppointments=initialBreadcrumbTrail(documents,hr,functions);
 assert.deepEqual(paths(fromAppointments),['/dashboard/hr',appointments,documents]);
 assert.equal(fromAppointments[1].label,'Hẹn nộp hồ sơ');
 const followUp='/screens/ListAdmissionApplication?tab=follow-up';
 const detail='/screens/ListAdmissionApplicationDetail/'+record+'?tab=follow-up';
 const consultation='/screens/AdmissionConsultation/'+record+'?tab=follow-up';
 assert.deepEqual(paths(initialBreadcrumbTrail(consultation,hr,functions)),['/dashboard/hr',followUp,detail,consultation]);
});

test('admissions account queue is the parent of its dossier and face registration links',()=>{
 const functions=grants('HR'),queue='/screens/AdmissionStudentAccounts';
 const detail='/screens/ListAdmissionApplicationDetail/'+record+'?returnTo=admission-accounts';
 const face='/screens/FaceEnrollment/41?admissionId='+record+'&returnTo=admission-accounts';
 assert.deepEqual(paths(initialBreadcrumbTrail(detail,hr,functions)),['/dashboard/hr',queue,detail]);
 assert.deepEqual(paths(initialBreadcrumbTrail(face,hr,functions)),['/dashboard/hr',queue,face]);
 assert.deepEqual(paths(initialBreadcrumbTrail(face,hr,functions.filter(grant=>grant!=='AdmissionConsultation'))),
  ['/dashboard/hr','/screens/FaceEnrollment',face]);
});

test('restoring browser history or reload recovers exact URLs while recalculating untrusted labels',()=>{
 const functions=grants('ADMIN'),list='/admin/users?roleId=3#accounts',edit='/admin/users/51/edit';
 let trail=initialBreadcrumbTrail(list,admin,functions);
 trail=updateBreadcrumbTrail(trail,'/admin/users/51/view',admin,functions);
 trail=updateBreadcrumbTrail(trail,edit,admin,functions);
 const serialized=JSON.parse(JSON.stringify(trail)).map(item=>({...item,label:'Client forged label'}));
 const restored=restoreBreadcrumbTrail(serialized,edit,admin,functions);
 assert.deepEqual(paths(restored),paths(trail));assert.equal(restored.at(-1).label,'Chỉnh sửa tài khoản');
 assert.equal(restored.some(item=>item.label==='Client forged label'),false);
 assert.deepEqual(paths(restoreBreadcrumbTrail(serialized,list,admin,functions)),['/dashboard/admin',list]);
});

test('permission revocation removes unavailable ancestors and cannot be bypassed by serialized history',()=>{
 const functions=grants('MANAGER'),detail='/screens/StudentProfileDetail/'+record;
 const prior=initialBreadcrumbTrail(detail,manager,functions);
 const reduced=functions.filter(code=>code!=='ListStudent');
 assert.deepEqual(paths(restoreBreadcrumbTrail(prior,detail,manager,reduced)),['/dashboard/manager',detail]);
 const revoked=reduced.filter(code=>code!=='StudentProfileDetail');
 const denied=restoreBreadcrumbTrail(prior,detail,manager,revoked);
 assert.deepEqual(paths(denied),['/dashboard/manager',detail]);assert.equal(denied.at(-1).label,'Không có quyền truy cập');
});

test('stale grants never expose another role dashboard or Admin navigation in breadcrumbs',()=>{
 const student=actor('STUDENT'),functions=[...grants('STUDENT'),'StudentProfileDetail','USER_ACCOUNTS'];
 for(const target of ['/dashboard/manager','/admin/users','/screens/StudentProfileDetail/'+record]){
  const trail=initialBreadcrumbTrail(target,student,functions);
  assert.equal(trail[0].href,'/dashboard/student');assert.equal(trail.at(-1).label,'Không có quyền truy cập');
  assert.equal(trail.slice(0,-1).some(item=>item.href.startsWith('/admin/')||item.href==='/dashboard/manager'),false);
 }
 assert.equal(breadcrumbHome({roleId:7,role:'MANAGER'},['DASHBOARD']),null);
});

test('workspace locations preserve queries and fragments while rejecting unsafe or external targets',()=>{
 assert.equal(breadcrumbLocation('/screens/ListNotification/?q=hello%20world#result'),'/screens/ListNotification?q=hello%20world#result');
 for(const target of ['https://evil.test/','//evil.test/path','javascript:alert(1)','/\\evil.test','/profile\n','/bad path',null,{}])assert.equal(breadcrumbLocation(target),null);
 const functions=grants('HR'),trail=initialBreadcrumbTrail('/screens/ListNotification',hr,functions);
 assert.deepEqual(updateBreadcrumbTrail(trail,'//evil.test/path',hr,functions),trail);
 const restored=restoreBreadcrumbTrail([{href:'https://evil.test',label:'Fake'},...trail],'/screens/ListNotification',hr,functions);
 assert.deepEqual(restored,trail);
});

test('leaving a forbidden page cannot turn its current-only label into a clickable ancestor',()=>{
 const student=actor('STUDENT'),functions=grants('STUDENT'),forbidden='/screens/StudentProfileDetail/'+record;
 const denied=initialBreadcrumbTrail(forbidden,student,functions);
 const next=updateBreadcrumbTrail(denied,'/screens/ViewNotification/'+other,student,functions);
 assert.deepEqual(paths(next),['/dashboard/student','/screens/ListNotification','/screens/ViewNotification/'+other]);
 assert.equal(next.some(item=>item.href===forbidden),false);
});

test('direct links never invent another entity ID for equipment receipts',()=>{

 const support=actor('IT_SUPPORT'),receipt=initialBreadcrumbTrail('/screens/AssetHandover_Receipt/'+record,support,grants('IT_SUPPORT'));
 assert.deepEqual(paths(receipt),['/dashboard/it-support','/screens/EquipmentHandoverDashboard','/screens/AssetHandover_Receipt/'+record]);
 assert.equal(receipt.some(item=>item.href==='/screens/AssetHandover/'+record),false);
});

test('equipment handovers and receipts preserve the class folder on reload',()=>{
 const support=actor('IT_SUPPORT'),functions=grants('IT_SUPPORT');
 const folder='/screens/ListEquipmentRequest_IT?folder='+record;
 for(const screen of ['EquipmentRequestDetail_IT','AssetHandover']){
  const detail='/screens/'+screen+'/'+other+'?folder='+record;
  assert.deepEqual(paths(initialBreadcrumbTrail(detail,support,functions)),['/dashboard/it-support',folder,detail]);
 }
 const receipt='/screens/AssetHandover_Receipt/'+other+'?folder='+record;
 const handover=equipmentRequestFolderPath(record,new URLSearchParams({equipmentView:'handover',equipmentStage:'ALL'}));
 assert.deepEqual(paths(initialBreadcrumbTrail(receipt,support,functions)),['/dashboard/it-support',handover,receipt]);
});

test('equipment receipt breadcrumbs keep the learner view, search and page in the class folder',()=>{
 const support=actor('IT_SUPPORT'),functions=grants('IT_SUPPORT');
 const filters=new URLSearchParams({equipmentView:'handover',equipmentStage:'ALL',equipmentSearch:'  Nguyễn An  ',equipmentPage:'2',equipmentLearner:'42',other:'irrelevant'});
 const folder=equipmentRequestFolderPath(record.toUpperCase(),filters);
 assert.equal(folder,'/screens/EquipmentHandoverDashboard?'+new URLSearchParams({folder:record,equipmentView:'handover',equipmentStage:'ALL',equipmentSearch:'Nguyễn An',equipmentPage:'2',equipmentLearner:'42'}));
 const receipt='/screens/AssetHandover_Receipt/'+other+folder.slice(folder.indexOf('?'));
 const trail=initialBreadcrumbTrail(receipt,support,functions);
 assert.deepEqual(paths(trail),['/dashboard/it-support',folder,receipt]);
 assert.equal(trail.at(-2).label,'Bàn giao theo học viên');
 assert.deepEqual(paths(updateBreadcrumbTrail(trail,folder,support,functions)),['/dashboard/it-support',folder]);
 assert.equal(equipmentRequestFolderPath('unassigned',filters),'/screens/ListEquipmentRequest_IT?folder=unassigned');
});

test('other equipment requests return to their independent queue and filters',()=>{
 const support=actor('IT_SUPPORT'),functions=grants('IT_SUPPORT');
 const parent=otherEquipmentPath(new URLSearchParams({equipmentSearch:'Đổi',equipmentType:'DAMAGED_EXCHANGE',equipmentStatus:'READY',equipmentPage:'2'}));
 const detail='/screens/AssetHandover/'+record+parent.slice(parent.indexOf('?'));
 const trail=initialBreadcrumbTrail(detail,support,functions);
 assert.deepEqual(paths(trail),['/dashboard/it-support','/screens/ListEquipmentRequest_IT',parent,detail]);
 assert.deepEqual(trail.slice(1,3).map(item=>item.label),['Tiếp nhận yêu cầu thiết bị','Yêu cầu khác']);
});

test('class timetable editing returns to its actual class when a valid context is present',()=>{
 const functions=grants('ADMIN'),target='/screens/TimeTable_EditSession/'+record+'?returnClassId='+other;
 assert.deepEqual(paths(initialBreadcrumbTrail(target,admin,functions)),['/dashboard/admin','/screens/CourseSchedules','/screens/ClassDetail/'+other,target]);
 const invalid='/screens/TimeTable_EditSession/'+record+'?returnClassId=not-a-valid-id';
 assert.deepEqual(paths(initialBreadcrumbTrail(invalid,admin,functions)),['/dashboard/admin','/screens/TimeTable_Manager',invalid]);
});

test('record siblings replace the current record, while returning from edit truncates to its parent',()=>{
 const functions=grants('MANAGER'),first='/screens/ClassDetail/'+record,second='/screens/ClassDetail/'+other;
 let trail=initialBreadcrumbTrail(first,manager,functions);
 trail=updateBreadcrumbTrail(trail,second,manager,functions);
 assert.deepEqual(paths(trail),['/dashboard/manager','/screens/ListClass',second]);
 trail=updateBreadcrumbTrail(trail,'/screens/EditClass/'+other,manager,functions);
 assert.deepEqual(paths(updateBreadcrumbTrail(trail,second,manager,functions,{replace:true})),['/dashboard/manager','/screens/ListClass',second]);
});

test('accounts without Dashboard use the first accessible home and master-data parents remain role scoped',()=>{
 const limited=['ListNotification','ViewNotification'];
 assert.equal(breadcrumbHome(hr,limited),'/screens/ListNotification');
 assert.deepEqual(paths(initialBreadcrumbTrail('/screens/ViewNotification/'+record,hr,limited)),['/screens/ListNotification','/screens/ViewNotification/'+record]);
 assert.deepEqual(paths(initialBreadcrumbTrail('/screens/EditClassroom/'+record,admin,grants('ADMIN'))),['/dashboard/admin','/screens/ListClassroom','/screens/EditClassroom/'+record]);
});

test('face scanning sits under the session attendance it was opened from',()=>{
 const lecturer=actor('LECTURER'),search='?status=ACTIVE&returnAttendance=1';
 assert.deepEqual(paths(initialBreadcrumbTrail('/screens/FaceAttendance/'+record+search,lecturer,grants('LECTURER'))),
  [dashboardPath(lecturer),'/screens/ListAttendance','/screens/ClassAttendance/'+record+search,'/screens/FaceAttendance/'+record+search]);
});
