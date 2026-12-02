// Formatting shared by the learner's certificate screens, the printable certificate and the public verification page.

export const CERTIFICATE_REQUIREMENTS = 'Điểm kiểm tra cuối kỳ trên 4 và điểm tổng kết trên 5.';

export const certificateStates = {
 ISSUED: {label: 'Đã cấp chứng chỉ', tone: 'success'},
 PENDING_ISSUE: {label: 'Đang cấp chứng chỉ', tone: 'info'},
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

/**
 * The two graduation conditions (scores), plus attendance for reference only: it no longer decides completion,
 * learners who miss many classes get reminder e-mails instead.
 */
export function requirementChecks(progress) {
 if (!progress) return [];
 const total = Number(progress.totalSessions || 0), attended = Number(progress.attendedSessions || 0), absent = Number(progress.absentSessions || 0);
 return [
  {key: 'attendance', label: 'Chuyên cần (tham khảo)', value: total ? `${attended}/${total} buổi` + (absent ? ` · vắng ${absent}` : '') : 'Chưa có lịch học', met: false, info: true},
  {key: 'final', label: 'Điểm cuối kỳ > 4', value: score(progress.finalScore), met: Boolean(progress.finalPass)},
  {key: 'total', label: 'Điểm tổng kết > 5', value: score(progress.totalScore), met: Boolean(progress.totalPass)}
 ];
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
