import test from 'node:test';
import assert from 'node:assert/strict';
import {changeEquipmentRequest,damageFields,incidentRequestLabels,lostEquipmentDamagePercent} from '../src/screens/equipmentReplacement.js';
import {display,forms} from '../src/screens/definitions.js';

test('a lost device uses 100 percent without a selector or upload',()=>{
 assert.equal(lostEquipmentDamagePercent,100);
 const lost=damageFields(true,lostEquipmentDamagePercent),damaged=damageFields(false,'70');
 assert.deepEqual(lost.map(field=>field.key),['oldEquipmentConfirmed','damageNote']);
 assert.ok(lost.every(field=>field.required));
 assert.equal(damaged.find(field=>field.key==='damageEvidence').required,true);
});

test('assessment accepts each 10 percent step and zero only requires a rejection reason',()=>{
 const initial=damageFields(false,''),zero=damageFields(false,'0');
 assert.deepEqual(initial.map(field=>field.key),['damagePercent']);
 assert.deepEqual(initial[0].source.map(option=>Number(option.id)),[0,10,20,30,40,50,60,70,80,90,100]);
 assert.deepEqual(zero.map(field=>field.key),['damagePercent','damageNote']);
 assert.ok(zero.every(field=>field.required));
});

test('the lecturer report types follow the selected loan and keep a custom title',()=>{
 const [lost,damaged]=Object.keys(incidentRequestLabels);
 const types=forms.AddEquipmentRequest.find(field=>field.key==='requestType').source;
 assert.deepEqual(types.map(type=>display(type)),['Báo mất thiết bị','Báo hư hỏng thiết bị',display('INITIAL'),display('SUPPLEMENT')]);
 const report=changeEquipmentRequest({requestType:'',title:'',quantity:3},'requestType',lost);
 assert.equal(report.title,'Báo mất thiết bị');
 assert.equal(report.quantity,1);
 const linked=changeEquipmentRequest(report,'previousLoanId','loan-1',[{id:'loan-1',equipmentGroupId:'kit'}]);
 const switched=changeEquipmentRequest(linked,'requestType',damaged);
 assert.equal(switched.title,'Báo hư hỏng thiết bị');
 assert.equal(switched.previousLoanId,'loan-1');
 assert.equal(switched.equipmentGroupId,'kit');
 const otherStudent=changeEquipmentRequest(switched,'studentId','2');
 assert.equal(otherStudent.previousLoanId,'');
 assert.equal(otherStudent.equipmentGroupId,'');
 const supplement=changeEquipmentRequest({...switched,title:'Bộ kít số 01'},'requestType','SUPPLEMENT');
 assert.equal(supplement.title,'Bộ kít số 01');
 assert.equal(supplement.previousLoanId,'');
 assert.equal(supplement.equipmentGroupId,'');
});
