// Pure helpers shared by the face registration and face check-in screens (no browser APIs).

/** Euclidean distance between two 128-value face descriptors. */
export function descriptorDistance(first, second) {
 if (!first || !second || first.length !== second.length) return Number.POSITIVE_INFINITY;
 let sum = 0;
 for (let index = 0; index < first.length; index++) {
  const difference = first[index] - second[index];
  sum += difference * difference;
 }
 return Math.sqrt(sum);
}

const area = box => Math.max(0, box?.width || 0) * Math.max(0, box?.height || 0);

/** The person closest to the camera has the largest face box. */
export function largestFace(faces = []) {
 return faces.reduce((best, face) => (!best || area(face.box) > area(best.box) ? face : best), null);
}

/** A face is usable when it is confidently detected and large enough to give a reliable descriptor. */
export function faceQuality(face, frameWidth, {minScore = 0.6, minWidthRatio = 0.18} = {}) {
 if (!face) return 'none';
 if (frameWidth > 0 && face.box.width < frameWidth * minWidthRatio) return 'far';
 if (face.score < minScore) return 'unclear';
 return 'ok';
}

/** Recently processed faces are not sent again until they expire (like a scanner ignoring a held barcode). */
export function recallRecent(entries, descriptor, now, maxDistance = 0.45) {
 let best = null, bestDistance = maxDistance;
 for (const entry of entries) {
  if (entry.until <= now) continue;
  const distance = descriptorDistance(entry.descriptor, descriptor);
  if (distance <= bestDistance) {best = entry; bestDistance = distance;}
 }
 return best;
}

export function rememberRecent(entries, entry, now, limit = 30) {
 return [...entries.filter(item => item.until > now), entry].slice(-limit);
}

export function similarityPercent(distance) {
 if (!Number.isFinite(Number(distance))) return 0;
 return Math.max(0, Math.min(100, Math.round((1 - Number(distance)) * 100)));
}

export const attendanceLabels = {PRESENT: 'Có mặt', LATE: 'Đi muộn', EXCUSED: 'Vắng có phép', ABSENT: 'Vắng'};

export function clock(value) {
 return value ? new Date(value).toLocaleTimeString('vi-VN', {timeZone: 'Asia/Ho_Chi_Minh', hour: '2-digit', minute: '2-digit'}) : '';
}

/** What the kiosk shows (and whether it beeps) for a check-in response. */
export function checkInFeedback(result) {
 const student = result?.student;
 const name = student?.studentName || 'Học viên';
 const status = attendanceLabels[student?.status] || '';
 switch (result?.outcome) {
  case 'CHECKED_IN': return {tone: 'success', sound: 'beep', title: name, detail: `${status} · ${clock(student?.checkedInAt)}`};
  case 'ALREADY': return {tone: 'info', sound: null, title: name, detail: `Đã điểm danh lúc ${clock(student?.checkedInAt)} (${status.toLowerCase()})`};
  case 'AMBIGUOUS': return {tone: 'warning', sound: 'error', title: 'Chưa chắc chắn', detail: 'Hãy nhìn thẳng vào camera và thử lại.'};
  default: return {tone: 'error', sound: 'error', title: 'Không nhận diện được', detail: 'Khuôn mặt chưa đăng ký hoặc không thuộc lớp này.'};
 }
}

/** How long (ms) a scan result suppresses another request for the same face. */
export function recentDuration(outcome) {
 return outcome === 'CHECKED_IN' || outcome === 'ALREADY' ? 8000 : outcome === 'AMBIGUOUS' ? 2000 : 3000;
}

export const lateOptions = [
 {value: '5', label: 'Muộn sau 5 phút'},
 {value: '10', label: 'Muộn sau 10 phút'},
 {value: '15', label: 'Muộn sau 15 phút'},
 {value: '30', label: 'Muộn sau 30 phút'},
 {value: 'never', label: 'Không tính đi muộn'}
];

export function lateAfterValue(option) {
 return option === 'never' ? null : Math.max(0, Math.min(240, Number(option) || 0));
}

export const enrollmentResults = {
 REGULAR: {label: 'Đi học đều', tone: 'success'},
 FREQUENT_ABSENCE: {label: 'Vắng nhiều', tone: 'warning'},
 WITHDRAWN: {label: 'Đã nghỉ học', tone: 'muted'},
 NO_SESSIONS: {label: 'Chưa có lịch học', tone: 'muted'}
};

export const CHECK_IN_CODE_LENGTH = 6;

/** Learners may type the code in lower case or with spaces/dashes; the server applies the same rule. */
export function normalizeCheckInCode(value) {
 return String(value ?? '').toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, CHECK_IN_CODE_LENGTH);
}

/** How an attendance record was made, for the lecturer's lists. */
export function checkInMethodLabel(method) {
 return {FACE: 'Quét tại lớp', SELF: 'Tự điểm danh', MANUAL: 'Thủ công'}[method] || '';
}

/** What the learner's screen shows (and plays) for a self check-in response. */
export function selfCheckInFeedback(result) {
 const status = attendanceLabels[result?.attendance?.status] || '';
 const time = clock(result?.attendance?.checkedInAt);
 switch (result?.outcome) {
  case 'CHECKED_IN': return {tone: 'success', sound: 'beep', done: true, title: 'Điểm danh thành công', detail: `${status} · ${time}`};
  case 'ALREADY': return {tone: 'info', sound: null, done: true, title: 'Bạn đã điểm danh', detail: `${status}${time ? ' lúc ' + time : ''}`};
  case 'FACE_MISMATCH': return {tone: 'error', sound: 'error', done: false, retry: Number(result.remainingAttempts) > 0, title: 'Khuôn mặt không khớp', detail: result.message};
  case 'WRONG_CODE': return {tone: 'error', sound: 'error', done: false, reset: true, title: 'Mã không còn hiệu lực', detail: result.message};
  case 'NO_FACE': return {tone: 'warning', sound: 'error', done: true, title: 'Chưa đăng ký khuôn mặt', detail: result.message};
  default: return {tone: 'warning', sound: 'error', done: true, title: result?.outcome === 'NOT_YET' ? 'Chưa đến giờ điểm danh' : 'Đã hết giờ điểm danh', detail: result?.message || ''};
 }
}

/** Prompts for the camera capture sequence: a little head movement gives more robust samples. */
