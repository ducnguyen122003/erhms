import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import {canScreen, screenNavigation, screenPath, screenRoute, screens} from '../src/screens/access.js';
import {certificateFileName, certificateStates, localDate, percent, requirementChecks, rosettePaths, score, shortDate, signatureName, verifyUrl, vietnameseDate} from '../src/screens/certificate/certificateFormat.js';

test('certificate dates use the Vietnamese wording and calendar day', () => {
 assert.equal(vietnameseDate('2025-09-20'), 'Ngày 20 tháng 09 năm 2025');
 assert.equal(shortDate('2025-09-20'), '20/09/2025');
 assert.equal(shortDate(null), '—');
 // 20:30 UTC is already the next day in Vietnam.
 assert.equal(localDate('2026-11-30T20:30:00Z'), '01/12/2026');
});

test('scores use a decimal comma and at most two decimals', () => {
 assert.equal(score(7.85), '7,85');
 assert.equal(score('5.004'), '5');
 assert.equal(score(8), '8');
 assert.equal(score(null), '—');
 assert.equal(percent(90), '90%');
});

test('graduation depends on scores only; attendance is shown for reference', () => {
 const checks = requirementChecks({attendedSessions: 3, totalSessions: 5, absentSessions: 2, attendancePercent: 60, finalScore: 4.5, totalScore: null,
  finalPass: true, totalPass: false});
 assert.deepEqual(checks.map(check => [check.key, check.value, check.met, Boolean(check.info)]), [
  ['attendance', '3/5 buổi · vắng 2', false, true], ['final', '4,5', true, false], ['total', '—', false, false]
 ]);
 assert.equal(checks.filter(check => !check.info).length, 2);
 assert.deepEqual(requirementChecks(null), []);
 assert.equal(requirementChecks({totalSessions: 0})[0].value, 'Chưa có lịch học');
});

test('certificate helpers build the verification link, signature and file name', () => {
 assert.equal(verifyUrl('https://192.168.1.5:8082/', '/public/CertificateVerify/ABCDEFGHJK23'), 'https://192.168.1.5:8082/public/CertificateVerify/ABCDEFGHJK23');
 assert.equal(signatureName('  Nguyễn Văn   Hùng '), 'Hùng');
 assert.equal(signatureName(null), '');
 assert.equal(certificateFileName('BKV-2026-00012'), 'Chung-chi-BKV-2026-00012');
 assert.equal(rosettePaths().length, 36);
 assert.ok(rosettePaths().every(path => path.startsWith('M') && path.endsWith('Z')));
 assert.deepEqual(Object.keys(certificateStates), ['ISSUED', 'PENDING_ISSUE', 'IN_PROGRESS', 'FAILED', 'WITHDRAWN']);
});

test('only learners see the certificate menu, while verification is public', () => {
 const student = {role: 'STUDENT', roleId: 3};
 const menu = screenNavigation(student, ['StudentResults', 'StudentCertificates']).map(item => item.code);
 assert.deepEqual(menu, ['StudentResults', 'StudentCertificates']);
 assert.equal(screens.StudentCertificates.title, 'Chứng chỉ');
 for (const role of ['ADMIN', 'LECTURER', 'ACCOUNTANT', 'IT_SUPPORT', 'MANAGER', 'HR']) {
  assert.equal(canScreen('StudentCertificates', {role}, ['StudentCertificates']), false, role);
 }
 assert.equal(canScreen('StudentCertificates', student, []), false);
 const id = '5b8a3a52-3c2e-4a3c-9a43-6b0b8a7c1d2e';
 assert.equal(screenRoute(screenPath('StudentCertificates', id)).id, id);
 assert.equal(screenPath('CertificateVerify', 'ABCDEFGHJK23'), '/public/CertificateVerify/ABCDEFGHJK23');
 assert.equal(canScreen('CertificateVerify', null, []), true);
 assert.ok(fs.existsSync(new URL('../src/screens/public/CertificateVerify.jsx', import.meta.url)));
});
