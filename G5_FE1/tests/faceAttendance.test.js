import test from 'node:test';
import assert from 'node:assert/strict';
import {canScreen, screenNavigation, screenPath, screenRoute} from '../src/screens/access.js';
import {workspaceRoute} from '../src/roles.js';
import {checkInFeedback, checkInMethodLabel, descriptorDistance, faceQuality, largestFace, lateAfterValue, normalizeCheckInCode, recallRecent, recentDuration, rememberRecent, selfCheckInFeedback, similarityPercent} from '../src/screens/face/faceMath.js';

const descriptor = value => Array.from({length: 128}, (_, index) => (index % 2 ? -value : value));

test('descriptor distance is Euclidean and rejects mismatched vectors', () => {
 assert.equal(descriptorDistance([0, 0], [3, 4]), 5);
 assert.equal(descriptorDistance(descriptor(0.1), descriptor(0.1)), 0);
 assert.equal(descriptorDistance([1], [1, 2]), Number.POSITIVE_INFINITY);
 assert.equal(descriptorDistance(null, [1]), Number.POSITIVE_INFINITY);
});

test('the closest (largest) face is chosen and must be clear and large enough', () => {
 const small = {box: {x: 0, y: 0, width: 60, height: 60}, score: 0.9};
 const large = {box: {x: 200, y: 100, width: 180, height: 200}, score: 0.8};
 assert.equal(largestFace([small, large]), large);
 assert.equal(largestFace([]), null);
 assert.equal(faceQuality(null, 640), 'none');
 assert.equal(faceQuality(small, 640), 'far');
 assert.equal(faceQuality({...large, score: 0.4}, 640), 'unclear');
 assert.equal(faceQuality(large, 640), 'ok');
 assert.equal(faceQuality(large, 640, {minWidthRatio: 0.4}), 'far');
});

test('a face that was just scanned is not sent again until its result expires', () => {
 const now = 1_000;
 let entries = rememberRecent([], {descriptor: descriptor(0.1), outcome: 'CHECKED_IN', until: now + recentDuration('CHECKED_IN')}, now);
 entries = rememberRecent(entries, {descriptor: descriptor(0.3), outcome: 'UNKNOWN', until: now + recentDuration('UNKNOWN')}, now);
 assert.equal(recallRecent(entries, descriptor(0.11), now + 100).outcome, 'CHECKED_IN');
 assert.equal(recallRecent(entries, descriptor(0.3), now + 2_000).outcome, 'UNKNOWN');
 assert.equal(recallRecent(entries, descriptor(0.3), now + 3_500), null);
 assert.equal(recallRecent(entries, descriptor(0.2), now + 100), null);
 assert.equal(rememberRecent(entries, {descriptor: descriptor(0.5), until: now + 20_000}, now + 9_000).length, 1);
 assert.ok(recentDuration('CHECKED_IN') > recentDuration('UNKNOWN'));
});

test('kiosk feedback beeps once only for a new check-in and explains the other outcomes', () => {
 const student = {studentName: 'Nguyễn Văn An', status: 'LATE', checkedInAt: '2026-11-30T01:20:00Z'};
 const success = checkInFeedback({outcome: 'CHECKED_IN', student});
 assert.deepEqual([success.tone, success.sound, success.title], ['success', 'beep', 'Nguyễn Văn An']);
 assert.match(success.detail, /^Đi muộn · 08:20$/);
 const already = checkInFeedback({outcome: 'ALREADY', student: {...student, status: 'PRESENT'}});
 assert.equal(already.sound, null);
 assert.match(already.detail, /Đã điểm danh lúc 08:20/);
 assert.equal(checkInFeedback({outcome: 'UNKNOWN'}).sound, 'error');
 assert.equal(checkInFeedback({outcome: 'AMBIGUOUS'}).tone, 'warning');
});

test('lateness option and similarity are bounded', () => {
 assert.equal(lateAfterValue('never'), null);
 assert.equal(lateAfterValue('15'), 15);
 assert.equal(lateAfterValue('999'), 240);
 assert.equal(similarityPercent(0.38), 62);
 assert.equal(similarityPercent(1.4), 0);
 assert.equal(similarityPercent('x'), 0);
});

test('typed check-in codes are normalised the same way as on the server', () => {
 assert.equal(normalizeCheckInCode(' k7m-2qx '), 'K7M2QX');
 assert.equal(normalizeCheckInCode('ab12cd34'), 'AB12CD');
 assert.equal(normalizeCheckInCode('đ@#'), '');
 assert.equal(normalizeCheckInCode(null), '');
 assert.equal(checkInMethodLabel('SELF'), 'Tự điểm danh');
 assert.equal(checkInMethodLabel('FACE'), 'Quét tại lớp');
 assert.equal(checkInMethodLabel(undefined), '');
});

test('learner feedback beeps only for a new check-in and says what to do next', () => {
 const attendance = {status: 'PRESENT', checkedInAt: '2026-11-30T01:05:00Z'};
 const success = selfCheckInFeedback({outcome: 'CHECKED_IN', attendance});
 assert.deepEqual([success.tone, success.sound, success.done], ['success', 'beep', true]);
 assert.equal(success.detail, 'Có mặt · 08:05');
 assert.equal(selfCheckInFeedback({outcome: 'ALREADY', attendance}).sound, null);
 const mismatch = selfCheckInFeedback({outcome: 'FACE_MISMATCH', remainingAttempts: 3, message: 'không khớp'});
 assert.deepEqual([mismatch.done, mismatch.retry, mismatch.sound], [false, true, 'error']);
 assert.equal(selfCheckInFeedback({outcome: 'FACE_MISMATCH', remainingAttempts: 0}).retry, false);
 assert.equal(selfCheckInFeedback({outcome: 'WRONG_CODE', message: 'sai'}).reset, true);
 assert.equal(selfCheckInFeedback({outcome: 'NOT_YET', message: 'chưa'}).title, 'Chưa đến giờ điểm danh');
 assert.equal(selfCheckInFeedback({outcome: 'ENDED', message: 'hết'}).done, true);
});

test('face screens follow the role matrix and appear in the right menus', () => {
 const roles = {ADMIN: 1, LECTURER: 2, STUDENT: 3, IT_SUPPORT: 5, MANAGER: 6, HR: 7};
 const expected = {FaceEnrollment: ['HR'], FaceAttendance: ['LECTURER'], AttendanceReport: ['LECTURER', 'MANAGER'], StudentCheckIn: ['STUDENT']};
 for (const [code, allowed] of Object.entries(expected)) {
  assert.equal(screenRoute(screenPath(code, '42'))?.screen.code, code);
  for (const [role, roleId] of Object.entries(roles)) {
   const user = {role, roleId};
   assert.equal(canScreen(code, user, [code]), allowed.includes(role), `${code} ${role}`);
   assert.equal(workspaceRoute(screenPath(code), user, [code]), allowed.includes(role) ? 'screen' : 'forbidden', `${code} ${role}`);
   assert.equal(workspaceRoute(screenPath(code), user, []), 'forbidden');
   // Face scanning and attendance statistics are reached from the attendance screen, not the sidebar.
   const inMenu = allowed.includes(role) && code !== 'FaceAttendance' && code !== 'AttendanceReport' && role !== 'MANAGER';
   assert.equal(screenNavigation(user, [code]).some(item => item.code === code), inMenu, `${code} menu ${role}`);
  }
 }
 const lecturer = screenNavigation({role: 'LECTURER', roleId: 2}, ['ListAttendance', 'FaceAttendance', 'FaceEnrollment', 'AttendanceReport']).map(item => item.code);
 assert.deepEqual(lecturer, ['ListAttendance']);
});
