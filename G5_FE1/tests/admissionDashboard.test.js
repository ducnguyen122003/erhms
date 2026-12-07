import test from 'node:test';
import assert from 'node:assert/strict';
import {admissionListQuery,admissionMenuActive,admissionTab} from '../src/screens/admissionDashboard.js';
import {admissionPath,canScreen,dashboardLink,screenNavigation,screenRoute} from '../src/screens/access.js';

test('the HR menu adds appointments using the permission from the admissions list',()=>{
 const user={role:'HR',roleId:7};
 const grants=['ListAdmissionApplication','ListAdmissionEnrollment','AdmissionContractSigning'];
 assert.deepEqual(screenNavigation(user,grants).map(item=>item.path),['/screens/ListAdmissionApplication','/screens/ListAdmissionApplication?tab=appointments','/screens/ListAdmissionApplication?tab=cancelled']);
 assert.equal(screenNavigation(user,grants)[2].label,'Hồ sơ hủy');
 for(const code of grants.slice(1))assert.equal(canScreen(code,user,grants),false);
 assert.equal(admissionMenuActive('ListAdmissionApplicationDetail','appointments','appointments'),true);
 assert.equal(admissionMenuActive('AdmissionConsultation','follow-up','intake'),true);
 assert.equal(admissionMenuActive('ListAdmissionApplication','appointments','intake'),false);
 assert.equal(admissionMenuActive('FaceEnrollment','appointments','appointments'),false);
 assert.equal(admissionMenuActive('ListAdmissionApplicationDetail','cancelled','cancelled'),true);
 assert.equal(admissionMenuActive('ListAdmissionApplication','cancelled','intake'),false);
 assert.equal(admissionTab(new URLSearchParams('tab=cancelled')),'cancelled');
 assert.equal(dashboardLink(user,{taskKey:'appointments'},grants),'/screens/ListAdmissionApplication?tab=appointments');
 assert.equal(dashboardLink(user,{taskKey:'contacted'},grants),'/screens/ListAdmissionApplication?tab=follow-up');
 assert.equal(admissionTab(new URLSearchParams('tab=invalid')),'intake');
 assert.equal(admissionPath('ListAdmissionApplicationDetail','appointments','1','documents'),'/screens/ListAdmissionApplicationDetail/1?tab=appointments&view=documents');
});

test('dedicated lists send an explicit status that the admissions API can filter before pagination',()=>{
 const filters={q:'Hồ sơ',status:'NEW',page:2};
 const query=admissionListQuery('appointments',filters);
 assert.deepEqual(Object.fromEntries(query),{tab:'appointments',q:'Hồ sơ',status:'DOCUMENT_APPOINTMENT',page:'2'});
 assert.equal(admissionListQuery('follow-up',filters).get('status'),'NEEDS_COUNSELING');
 assert.equal(admissionListQuery('intake',filters).get('status'),'NEW');
 assert.equal(admissionListQuery('cancelled',filters).get('status'),'NOT_PROCEEDING');
});

test('student account provisioning has its own admissions menu and requires both dossier grants',()=>{
 const user={role:'HR',roleId:7};
 const grants=['ListAdmissionApplication','ListAdmissionApplicationDetail','AdmissionConsultation','FaceEnrollment'];
 const code='AdmissionStudentAccounts',path='/screens/'+code;
 assert.deepEqual(screenNavigation(user,grants).map(item=>item.path),[
  '/screens/ListAdmissionApplication','/screens/ListAdmissionApplication?tab=appointments','/screens/ListAdmissionApplication?tab=cancelled',path,'/screens/FaceEnrollment'
 ]);
 assert.equal(screenRoute(path)?.screen.code,code);
 assert.equal(screenRoute(path+'/1'),null);
 for(const grant of ['ListAdmissionApplicationDetail','AdmissionConsultation'])
  assert.equal(canScreen(code,user,grants.filter(entry=>entry!==grant)),false);
 assert.equal(canScreen(code,{role:'MANAGER',roleId:6},grants),false);
});
