import test from 'node:test';
import assert from 'node:assert/strict';
import {incidentRecoveryFields,recoveredAssetStates} from '../src/screens/definitions.js';

test('confirming an incident recovery asks for the receipt only while the learner still has the device',()=>{
 const outstanding=incidentRecoveryFields({loanId:'1',loanReturnedAt:null});
 assert.deepEqual(outstanding.map(field=>[field.key,field.type,field.required]),[['receivedChecked','checkbox',true],['assetStatus','select',true]]);
 const returned=incidentRecoveryFields({loanId:'1',loanReturnedAt:'2026-12-07T08:00:00Z'});
 assert.deepEqual(returned.map(field=>field.key),['assetStatus']);
 assert.deepEqual(returned[0].source.map(state=>state.id),['AVAILABLE','MAINTENANCE']);
 assert.equal(returned[0].source,recoveredAssetStates);
});
