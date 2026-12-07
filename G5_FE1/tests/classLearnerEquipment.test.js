import test from 'node:test';
import assert from 'node:assert/strict';
import {loanState} from '../src/screens/classLearnerEquipment.js';

test('the learner manager sees whether each borrowed device is due, overdue, returned or under an incident',()=>{
 const now=Date.parse('2026-12-07T10:00:00Z');
 assert.deepEqual(loanState({returnDueAt:'2027-02-26T16:59:00Z',returnStatus:'ACTIVE'},now),{label:'Đang mượn',tone:''});
 assert.deepEqual(loanState({returnDueAt:'2027-02-26T16:59:00Z',returnStatus:'RETURN_DUE'},now),{label:'Chờ thu hồi',tone:'is-warning'});
 assert.deepEqual(loanState({returnDueAt:'2026-12-01T00:00:00Z',returnStatus:'RETURN_DUE'},now),{label:'Quá hạn trả',tone:'is-danger'});
 assert.deepEqual(loanState({returnDueAt:null,returnStatus:'ACTIVE'},now),{label:'Đang mượn',tone:''});
 assert.deepEqual(loanState({returnedAt:'2026-12-02T00:00:00Z',returnDueAt:'2026-12-01T00:00:00Z'},now),{label:'Đã trả',tone:''});
 assert.equal(loanState({openIncident:true,returnedAt:'2026-12-02T00:00:00Z'},now).label,'Có sự cố đang xử lý');
});
