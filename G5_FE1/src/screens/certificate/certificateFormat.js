// Formatting shared by the learner's certificate screens, the printable certificate and the public verification page.

export const CERTIFICATE_REQUIREMENTS = 'Khóa học đã kết thúc, điểm đã công bố đạt yêu cầu, thiết bị đã trả đủ, học phí và bồi thường đã tất toán.';

export const certificateStates = {
 ISSUED: {label: 'Đã cấp chứng chỉ', tone: 'success'},
 PENDING_ISSUE: {label: 'Đang cấp chứng chỉ', tone: 'info'},
 AWAITING: {label: 'Đã đạt · chờ hoàn tất thủ tục', tone: 'info'},
 IN_PROGRESS: {label: 'Đang học', tone: 'info'},
 FAILED: {label: 'Không đạt · Không cấp chứng chỉ', tone: 'danger'},
 WITHDRAWN: {label: 'Đã thôi học · Không cấp chứng chỉ', tone: 'muted'}
};

const isoDay = value => /^(\d{4})-(\d{2})-(\d{2})/.exec(String(value || ''));

/** "Ngày 20 tháng 09 năm 2025", the wording printed on Vietnamese certificates. */
export function vietnameseDate(value) {
 const match = isoDay(value);
 return match ? `Ngày ${match[3]} tháng ${match[2]} năm ${match[1]}` : '';
}

export function shortDate(value) {
 const match = isoDay(value);
 return match ? `${match[3]}/${match[2]}/${match[1]}` : '—';
}

/** Calendar day of an instant in Vietnam, e.g. a session start stored in UTC. */
export function localDate(value) {
 if (!value) return '—';
 const date = new Date(value);
 return Number.isNaN(date.getTime()) ? '—' : date.toLocaleDateString('vi-VN', {timeZone: 'Asia/Ho_Chi_Minh', day: '2-digit', month: '2-digit', year: 'numeric'});
}

/** Scores use the Vietnamese decimal comma and at most two decimals: 7.85 -> "7,85", 8 -> "8". */
export function score(value) {
 if (value === null || value === undefined || value === '' || Number.isNaN(Number(value))) return '—';
 return Number(value).toLocaleString('vi-VN', {maximumFractionDigits: 2});
}

export function percent(value) {
 return value === null || value === undefined ? '—' : score(value) + '%';
}

export function verifyUrl(origin, path) {
 return String(origin || '').replace(/\/$/, '') + path;
}

/** Saved PDF name suggested by the browser's print dialog. */
export function certificateFileName(number) {
 return 'Chung-chi-' + String(number || 'BK-VTCMS').replace(/[^A-Za-z0-9-]/g, '');
}

const money = value => Number(value || 0).toLocaleString('vi-VN') + ' đ';

/**
 * The completion conditions shown to the learner: the course has ended, the scores pass, every borrowed device is
 * back and the money is settled (tuition, equipment compensation). Attendance is shown for reference only: it no
 * longer decides completion, learners who miss many classes get reminder e-mails instead.
 * Without `completion` (e.g. a failed course) only the scores are listed.
 */
export function requirementChecks(progress, completion) {
 if (!progress) return [];
 const total = Number(progress.totalSessions || 0), attended = Number(progress.attendedSessions || 0), absent = Number(progress.absentSessions || 0);
 const checks = [];
 if (completion) checks.push({key: 'ended', label: 'Khóa học đã kết thúc',
  value: completion.endsOn ? (completion.courseEnded ? 'Ngày ' : 'Đến ngày ') + shortDate(completion.endsOn) : completion.courseEnded ? 'Đã kết thúc' : 'Chưa kết thúc',
  met: Boolean(completion.courseEnded)});
 checks.push({key: 'final', label: 'Điểm cuối kỳ > 4', value: score(progress.finalScore), met: Boolean(progress.finalPass)},
  {key: 'total', label: 'Điểm tổng kết từ 5 trở lên', value: score(progress.totalScore), met: Boolean(progress.totalPass)});
 if (completion) {
  checks.push({key: 'equipment', label: 'Đã trả đủ thiết bị',
   value: completion.equipmentReturned ? 'Đã trả đủ' : `Còn ${completion.outstandingEquipment} thiết bị`, met: Boolean(completion.equipmentReturned)});
  const owed = [];
  if (!completion.tuitionSettled) owed.push('Học phí còn ' + money(completion.tuitionOutstanding));
  if (!completion.compensationSettled) owed.push('Bồi thường chờ quyết toán');
  checks.push({key: 'settled', label: 'Đã tất toán học phí & bồi thường', value: completion.settled ? 'Đã tất toán' : owed.join(' · '), met: Boolean(completion.settled)});
 }
 checks.push({key: 'attendance', label: 'Chuyên cần (tham khảo)', value: total ? `${attended}/${total} buổi` + (absent ? ` · vắng ${absent}` : '') : 'Chưa có lịch học', met: false, info: true});
 return checks;
}

/** Last word of a Vietnamese full name (the given name), used for the handwritten-style signature. */
export function signatureName(fullName) {
 const parts = String(fullName || '').trim().split(/\s+/).filter(Boolean);
 return parts.length ? parts.at(-1) : '';
}

/**
 * Guilloché rosette like the security pattern on printed certificates: several phase-shifted wavy rings.
 * Returns SVG path data centred on (0,0) within a radius of 1.
 */
export function rosettePaths() {
 const rings = [
  {radius: 0.78, amplitude: 0.17, waves: 26, copies: 16},
  {radius: 0.47, amplitude: 0.13, waves: 18, copies: 12},
  {radius: 0.2, amplitude: 0.07, waves: 12, copies: 8}
 ];
 const paths = [];
 for (const ring of rings) {
  for (let copy = 0; copy < ring.copies; copy++) {
   const phase = copy * 2 * Math.PI / ring.waves / ring.copies * 2;
   const points = [];
   for (let step = 0; step <= 360; step++) {
    const angle = step / 360 * 2 * Math.PI;
    const r = ring.radius + ring.amplitude * Math.sin(ring.waves * angle + phase) * Math.cos(angle * 3 + copy);
    points.push((r * Math.cos(angle)).toFixed(4) + ' ' + (r * Math.sin(angle)).toFixed(4));
   }
   paths.push('M' + points.join('L') + 'Z');
  }
 }
 return paths;
}
