import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import {canScreen,classLearnerPath,dashboardLink,screenNavigation,screenPath,screenRoute,screens,screenTitle} from '../src/screens/access.js';
import {firstAllowedPath,rolesById,workspaceRoute} from '../src/roles.js';

const roles=Object.values(rolesById);
const roleId=role=>Number(Object.keys(rolesById).find(id=>rolesById[id]===role));
const grants=role=>[...new Set(Object.values(screens).filter(s=>!s.public&&s.roles.includes(role)).map(s=>s.functionCode))];
test('only managers with an active grant can open the legacy account provisioning link',()=>{
 const code='ListStudentAccount',path='/screens/'+code;
 for(const [index,role] of roles.entries()){
  const user={role,roleId:roleId(role)};
  assert.equal(workspaceRoute(path,user,[code]),role==='MANAGER'?'screen':'forbidden',role);
  assert.equal(workspaceRoute(path,user,[]),'forbidden',role);
 }
 assert.equal(screenRoute(path).screen.code,code);
 assert.notEqual(screens[code].fe,screens.ListStudent.fe);
});
test('the manager sidebar shows class management, class tracking and training closure and respects their grants',()=>{
 const user={role:'MANAGER',roleId:6};
 assert.deepEqual(screenNavigation(user,grants(user.role)).map(item=>item.code),['ListClass','ListClassProgress','ListTrainingClosure']);
 assert.deepEqual(screenNavigation(user,['ListClassProgress']).map(item=>item.label),['Theo dõi lớp học']);
 assert.deepEqual(screenNavigation(user,['ListTrainingClosure']).map(item=>item.label),['Hoàn tất đào tạo & đóng hồ sơ']);
 assert.deepEqual(screenNavigation(user,['ListStudentAccount','ListStudent']),[]);
});
test('training closure belongs to the learner manager only, never to IT support',()=>{
 const support={role:'IT_SUPPORT',roleId:5},closure=['ListTrainingClosure','TrainingClosureDetail','TrainingClosureDetail_Ready','TrainingClosureDetail_Withdrawal','RecordWithdrawal'];
 for(const code of closure){
  assert.deepEqual(screens[code].roles,['MANAGER'],code);
  assert.equal(canScreen(code,support,closure),false,code);
  assert.equal(canScreen(code,{role:'MANAGER',roleId:6},closure),true,code);
 }
 assert.ok(!screenNavigation(support,[...grants('IT_SUPPORT'),...closure]).some(item=>closure.includes(item.code)));
 assert.equal(workspaceRoute(screenPath('ListTrainingClosure'),support,closure),'forbidden');
});
test('all enabled workspace and public screens have implementations',()=>{
 let business=0,pages=0;
 for(const screen of Object.values(screens)){
  if(screen.code===screen.functionCode&&!screen.public&&screen.roles.length>0){assert.ok(fs.existsSync(new URL('../src/screens/pages/'+screen.code+'.jsx',import.meta.url)),screen.code);business++;}
  else if(screen.public&&screen.fe==='FE-03'){assert.ok(fs.existsSync(new URL('../src/screens/public/'+screen.code+'.jsx',import.meta.url)));pages++;}
  else assert.ok(screenPath(screen.code).startsWith('/'));
 }
 assert.ok(business>0);assert.equal(pages,10);
});
test('IT intake pages share one menu entry and handover keeps its own entry',()=>{
 const support={role:'IT_SUPPORT',roleId:5},permissions=['ListEquipmentRequest_IT'];
 const screens=['ListEquipmentRequest_IT','ListOtherEquipmentRequests_IT','EquipmentHandoverDashboard'];
 assert.deepEqual(screenNavigation(support,permissions).map(({code,label})=>[code,label]),[
  ['ListEquipmentRequest_IT','Tiếp nhận yêu cầu thiết bị'],['EquipmentHandoverDashboard','Bàn giao thiết bị']
 ]);
 for(const [index,taskKey] of ['pending','otherRequests','handovers'].entries()){
  const code=screens[index],path=screenPath(code);
  assert.equal(dashboardLink(support,{taskKey},permissions),path);
  assert.equal(workspaceRoute(path,support,permissions),'screen');
  assert.equal(workspaceRoute(path,support,[]),'forbidden');
  assert.equal(canScreen(code,{role:'MANAGER'},permissions),false);
  assert.ok(fs.existsSync(new URL('../src/screens/pages/'+code+'.jsx',import.meta.url)));
 }
});
test('initial equipment requests share the lecturer menu and require both existing permissions',()=>{
 const initial='InitialEquipmentRequests',list='ListEquipmentRequest',create='AddEquipmentRequest';
 const path=screenPath(initial),lecturer={role:'LECTURER',roleId:2};
 assert.equal(screenRoute(path).screen.code,initial);
 assert.equal(screenRoute(path+'/42'),null);
 assert.ok(fs.existsSync(new URL('../src/screens/pages/'+initial+'.jsx',import.meta.url)));
 assert.equal(workspaceRoute(path,lecturer,[list,create]),'screen');
 assert.equal(workspaceRoute(path,lecturer,[list]),'forbidden');
 assert.equal(workspaceRoute(path,lecturer,[create]),'forbidden');
 assert.equal(canScreen(initial,{role:'IT_SUPPORT'},[list,create]),false);
 assert.equal(canScreen(list,lecturer,[list]),true);
 assert.deepEqual(screenNavigation(lecturer,[list,create]).map(item=>item.code),[list]);
});
test('IT recovery and incidents share a menu entry while either individual grant still works',()=>{
 const support={role:'IT_SUPPORT',roleId:5},accountant={role:'ACCOUNTANT',roleId:4};
 const recovery='ListAssetRecovery',incidents='ListAssetIncident',functions=[recovery,incidents];
 assert.deepEqual(screenNavigation(support,functions).map(({code,label})=>[code,label]),[[recovery,'Thu hồi & sự cố thiết bị']]);
 for(const [taskKey,code] of [['returns',recovery],['incidents',incidents]]){
  assert.equal(dashboardLink(support,{taskKey},functions),screenPath(code));
  assert.deepEqual(screenNavigation(support,[code]).map(item=>item.code),[code]);
 }
 assert.deepEqual(screenNavigation(accountant,functions),[]);
});
test('proposed rights and grants outside the declared role do not enable business screens',()=>{
 for(const role of ['ADMIN','LECTURER','HR'])assert.equal(canScreen('SendNotification',{role},['SendNotification']),false);
 assert.equal(canScreen('AssetDetail',{role:'LECTURER'},['AssetDetail']),false);
 assert.equal(canScreen('HistoryAssetAssignment',{role:'ACCOUNTANT'},['HistoryAssetAssignment']),false);
 assert.equal(canScreen('AssetIncidentDetail',{role:'MANAGER'},['AssetIncidentDetail']),false);
});
test('class creation requires the Manager role and its own grant independently of class viewing',()=>{
 const path=screenPath('AddClass');
 assert.equal(path,'/screens/AddClass');
 assert.equal(screens.CourseSchedules.roles.includes('ADMIN'),true);
 assert.equal(screenRoute(path).screen.code,'AddClass');
 for(const [index,role] of roles.entries()){
  const user={roleId:roleId(role),role};
  assert.equal(workspaceRoute(path,user,['AddClass']),role==='MANAGER'?'screen':'forbidden',role);
  assert.equal(workspaceRoute(path,user,['ListClass','ClassDetail']),'forbidden',role);
 }
});

test('managers can view class plans and calendars while only Admin can edit them',()=>{
 for(const code of ['ClassDetail','TimeTable_Manager']){
  for(const role of ['ADMIN','MANAGER'])assert.equal(canScreen(code,{role},[code]),true);
 }
 assert.equal(canScreen('ListClass',{role:'ADMIN'},['ListClass']),false);
 assert.equal(canScreen('ListClass',{role:'MANAGER'},['ListClass']),true);
 for(const code of ['EditClass','TimeTable_EditSession','TimeTable_Conflict']){
  assert.equal(canScreen(code,{role:'ADMIN'},[code]),true);
  assert.equal(canScreen(code,{role:'MANAGER'},[code]),false);
 }
});
test('within-class learner details require the Manager role, a learner ID and both data grants',()=>{
 const code='ClassLearnerDetail',classId='b1204aa1-2e67-4ec9-a705-6e686890a8a2';
 assert.equal(classLearnerPath(classId,42),'/screens/ClassLearnerDetail/42?classId='+classId);
 const path=screenPath(code,42),functions=['ClassProgressDetail','StudentProfileDetail'];
 assert.equal(screenRoute(path)?.id,'42');
 assert.equal(screenRoute(screenPath(code)),null);
 assert.equal(screenRoute(screenPath(code,classId)),null);
 const manager={role:'MANAGER',roleId:6};
 assert.equal(workspaceRoute(path,manager,functions),'screen');
 for(const grant of functions)assert.equal(workspaceRoute(path,manager,[grant]),'forbidden');
 assert.equal(workspaceRoute(path,{role:'ADMIN',roleId:1},functions),'forbidden');
 assert.ok(fs.existsSync(new URL('../src/screens/pages/'+code+'.jsx',import.meta.url)));
});
test('business routes validate identifiers and apply revocation and role scoping',()=>{
 const manager={roleId:6,role:'MANAGER'},student={roleId:3,role:'STUDENT'};
 for(const id of ['42','b1204aa1-2e67-4ec9-a705-6e686890a8a2'])assert.equal(screenRoute('/screens/ClassDetail/'+id).id,id);
 for(const path of ['/screens/Unknown','/screens/ClassDetail/../admin','/screens/ClassDetail/0','/screens/ClassDetail/bad-id','/screens/ClassDetail/42/extra'])assert.equal(screenRoute(path),null);
 assert.equal(workspaceRoute('/screens/ClassDetail/42',manager,['ClassDetail']),'screen');
 assert.equal(workspaceRoute('/screens/ClassDetail/42',manager,[]),'forbidden');
 assert.equal(workspaceRoute('/screens/ClassDetail/42',student,['ClassDetail']),'forbidden');
 assert.equal(workspaceRoute('/screens/ClassDetail/42',{roleId:8,role:'MANAGER'},['ClassDetail']),'unsupported');
});
test('menu links only include granted role screens and never expose a student request or withdrawal action',()=>{
 roles.forEach((role,index)=>{const user={role,roleId:roleId(role)};for(const item of screenNavigation(user,grants(role)))assert.equal(canScreen(item.code,user,grants(role)),true);});
 const student={roleId:3,role:'STUDENT'},codes=screenNavigation(student,grants('STUDENT')).map(item=>item.code);
 assert.ok(codes.includes('StudentAssets'));assert.ok(codes.includes('StudentResults'));assert.ok(!codes.includes('AddEquipmentRequest'));assert.ok(!codes.includes('RecordWithdrawal'));
 assert.ok(!codes.includes('StudentAttendance'));
 assert.deepEqual(screenNavigation(student,['StudentAttendance','StudentResults']).map(({label,path})=>[label,path]),[['Bảng điểm của tôi','/screens/StudentResults']]);
 assert.deepEqual(screenNavigation(student,[]),[]);
});
test('the grade entry menu belongs to lecturers with the gradebook grant',()=>{
 const code='ClassGradebook',path=screenPath(code),lecturer={role:'LECTURER',roleId:2},manager={role:'MANAGER',roleId:6};
 assert.deepEqual(screenNavigation(lecturer,[code]).map(({label,path})=>({label,path})),[{label:'Nhập điểm',path}]);
 assert.equal(dashboardLink(lecturer,{taskKey:'grades'},[code]),path);
 assert.equal(screenTitle(code,manager),'Bảng điểm lớp học');
 assert.equal(workspaceRoute(path,lecturer,[]),'forbidden');
 for(const role of roles.filter(role=>role!=='LECTURER'))assert.deepEqual(screenNavigation({role},[code]),[]);
});
test('every role can open notifications without a sidebar entry, including accounts with only the notification grant',()=>{
 const path=screenPath('ListNotification');
 for(const [index,role] of roles.entries()){
  const user={role,roleId:roleId(role)};
  assert.ok(!screenNavigation(user,grants(role)).some(item=>item.code==='ListNotification'),role);
  assert.equal(firstAllowedPath(user,['ListNotification']),path,role);
  assert.equal(workspaceRoute(path,user,['ListNotification']),'screen',role);
  assert.equal(workspaceRoute(path,user,[]),'forbidden',role);
 }
});
test('legacy account and dashboard paths keep their existing contracts',()=>{
 assert.equal(screenPath('EditUser',42),'/admin/users/42/edit');assert.equal(screenPath('EditUser'),'/admin/users/new');assert.equal(screenPath('UserProfile_AdminView',42),'/admin/users/42/view');
 assert.equal(screenPath('Dashboard_Admissions'),'/dashboard/hr');assert.equal(screenPath('Contact'),'/public/Contact');
});
test('dashboard records and tasks lead to the appropriate role screen and respect revocation',()=>{
 const id='b1204aa1-2e67-4ec9-a705-6e686890a8a2';
 assert.equal(dashboardLink({role:'LECTURER'},{panelKey:'classes',row:{id}},['ClassDetail_Lecturer']),'/screens/ClassDetail_Lecturer/'+id);
 assert.equal(dashboardLink({role:'MANAGER'},{panelKey:'classes',row:{id}},['ClassDetail']),'/screens/ClassDetail/'+id);
 assert.equal(dashboardLink({role:'MANAGER'},{panelKey:'classes',row:{id}},[]),null);
 assert.equal(dashboardLink({role:'ACCOUNTANT'},{panelKey:'transactions',row:{id}},['PaymentDetail']),null);
 assert.equal(dashboardLink({role:'STUDENT'},{panelKey:'equipment',row:{id}},['StudentAssetReceipt']),'/screens/StudentAssetReceipt/'+id);
 assert.equal(dashboardLink({role:'MANAGER'},{taskKey:'drafts'},['ListTrainingContract']),null);
 assert.equal(dashboardLink({role:'MANAGER'},{panelKey:'assignments',row:{id}},[]),null);
 assert.equal(screenPath('ChangePassword'),'/screens/ChangePassword');
});

test('master data screens have distinct components and strict role permissions',()=>{
 const groups=[['Classroom','ADMIN']];
 for(const [suffix,role] of groups){
  for(const mode of ['List','Add','Edit']){
   const code=mode+suffix;assert.equal(screens[code].functionCode,code);
   assert.equal(canScreen(code,{role},[code]),true);assert.equal(canScreen(code,{role},[]),false);
   for(const other of roles.filter(r=>r!==role))assert.equal(canScreen(code,{role:other},[code]),false);
  }
  assert.ok(screenNavigation({role},grants(role)).some(item=>item.code==='List'+suffix));
 }
});
test('retired catalog and course editors stay blocked for all roles even with stale grants',()=>{
 const codes=['ListProfession','AddProfession','EditProfession','ListCourse','AddCourse','EditCourse','CourseDetail','ListEquipmentGroup','AddEquipmentGroup','EditEquipmentGroup','ListStorageLocation','AddStorageLocation','EditStorageLocation'];
 for(const code of codes){
  const path=screenPath(code,code.startsWith('Edit')||code==='CourseDetail'?42:null);
  assert.equal(workspaceRoute(path,{roleId:1,role:'ADMIN'},codes),'forbidden',code);
  assert.equal(workspaceRoute(path,{roleId:1,role:'ADMIN'},[]),'forbidden',code);
  for(const [index,role] of roles.entries())if(role!=='ADMIN'){
   assert.equal(canScreen(code,{role},codes),false,role+': '+code);
   assert.equal(workspaceRoute(path,{roleId:roleId(role),role},codes),'forbidden',role+': '+code);
  }
 }
 for(const role of roles){
  const menu=screenNavigation({role},codes).map(item=>item.code);
  for(const code of ['ListProfession','ListCourse','ListEquipmentGroup','ListStorageLocation'])assert.equal(menu.includes(code),false,role+': '+code);
 }
 assert.equal(canScreen('PublicCourseDetail',null,[]),true);
});

test('retired accounting and contract screens reject stale grants',()=>{
 const retired=['ListTrainingContract','AddTrainingContract','EditTrainingContract','TrainingContractDetail','ContractSignature','ListPayment','PaymentDetail','TuitionDetail_Student','DepositList','StudentDepositRefund','StudentRetake'];
 for(const role of roles)for(const code of retired){
  const user={role,roleId:roleId(role)};
  assert.equal(screenRoute(screenPath(code)),null);
  assert.equal(canScreen(code,user,retired),false);
 }
});
test('class tracking is separate from class creation and read-only',()=>{
 assert.deepEqual(screens.ListClass.action,['Tạo lớp học','AddClass']);
 assert.equal(screens.ListClassProgress.action,undefined);
 assert.equal(screens.ListClassProgress.target,'ClassProgressDetail');
 assert.equal(screens.ClassProgressDetail.back,'ListClassProgress');
 assert.equal(screens.ClassLearnerDetail.back,'ClassProgressDetail');
 const manager={role:'MANAGER',roleId:6};
 assert.equal(canScreen('ClassProgressDetail',manager,['ClassProgressDetail']),true);
 assert.equal(canScreen('ClassProgressDetail',manager,['ClassDetail','ListClass']),false);
 assert.equal(canScreen('ClassLearnerDetail',manager,['ClassDetail','StudentProfileDetail']),false);
 assert.equal(canScreen('ListClassProgress',{role:'LECTURER'},['ListClassProgress']),false);
});
