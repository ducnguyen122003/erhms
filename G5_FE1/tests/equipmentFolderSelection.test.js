import test from 'node:test';
import assert from 'node:assert/strict';
import {selectableRequest, selectionShortages} from '../src/screens/equipmentFolderSelection.js';

test('only pending requests with a learner and an equipment type can be selected for intake', () => {
 assert.equal(selectableRequest({status: 'NEW', equipmentGroupId: 'kit', studentId: 7}), true);
 assert.equal(selectableRequest({status: 'PREPARING', equipmentGroupId: 'kit', studentId: 7}), false);
 assert.equal(selectableRequest({status: 'NEW', equipmentGroupId: null, studentId: 7}), false);
 assert.equal(selectableRequest({status: 'NEW', equipmentGroupId: 'kit', studentId: null}), false);
});

test('a selection is checked against the stock of each equipment type', () => {
 const stock = [{id: 'kit', name: 'Bộ kít', required: 3, available: 2}, {id: 'tool', name: 'Dụng cụ', required: 1, available: 0}];
 const request = (id, type) => ({id, equipmentGroupId: type, quantity: 1});
 assert.deepEqual(selectionShortages([request(1, 'kit'), request(2, 'kit')], stock), []);
 assert.deepEqual(selectionShortages([request(1, 'kit'), request(2, 'kit'), request(3, 'kit')], stock),
  [{id: 'kit', name: 'Bộ kít', required: 3, available: 2}]);
 assert.deepEqual(selectionShortages([request(4, 'tool')], stock).map(item => item.name), ['Dụng cụ']);
 assert.deepEqual(selectionShortages([], stock), []);
});
