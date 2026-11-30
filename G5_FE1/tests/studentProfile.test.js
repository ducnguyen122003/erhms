import test from 'node:test';
import assert from 'node:assert/strict';
import {studentNameParts} from '../src/screens/studentProfileFields.js';

test('legacy records derive editable name parts and single-name learners can still save', () => {
 assert.deepEqual(studentNameParts({fullName: 'Nguyễn Thị Minh An'}), {
  familyName: 'Nguyễn', middleName: 'Thị Minh', givenName: 'An',
 });
 assert.deepEqual(studentNameParts({fullName: 'An'}), {familyName: '', middleName: '', givenName: 'An'});
});

test('explicit name parts are preserved until the account name changes', () => {
 const parts = {familyName: 'Nguyễn Phúc', middleName: '', givenName: 'Minh An'};
 assert.deepEqual(studentNameParts({fullName: 'Nguyễn Phúc Minh An', ...parts}), parts);
 assert.deepEqual(studentNameParts({fullName: 'Trần Minh Anh', ...parts}), {
  familyName: 'Trần', middleName: 'Minh', givenName: 'Anh',
 });
});
