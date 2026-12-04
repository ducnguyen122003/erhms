// Head pose and capture-quality rules for the guided Face ID registration and the check-in scanners.
// Pure functions (no browser APIs) so they can be unit-tested with synthetic landmarks.
//
// Landmarks follow the 68-point iBUG layout returned by face-api.js, in image pixels (x right, y down):
// 30 nose tip, 36/39 outer/inner corner of the subject's right eye (left side of the image),
// 42/45 inner/outer corner of the subject's left eye, 48/54 mouth corners.

const mid = (first, second) => ({x: (first.x + second.x) / 2, y: (first.y + second.y) / 2});

/**
 * Approximate head pose from 2D landmarks.
 * - yaw: about -1…1, 0 when facing the camera, positive when the subject turns to THEIR left
 *   (roughly 0.2 ≈ 18°, 0.3 ≈ 27°).
 * - pitch: where the nose tip sits between the eye line (0) and the mouth (1); about 0.5 facing the camera,
 *   smaller when looking up, larger when looking down (0.06 ≈ 8°). It differs between people, so compare it
 *   with the person's own frontal value.
 * - roll: tilt of the eye line in degrees.
 */
export function headPose(points) {
 if (!Array.isArray(points) || points.length < 55) return null;
 const rightEye = mid(points[36], points[39]), leftEye = mid(points[42], points[45]);
 const roll = Math.atan2(leftEye.y - rightEye.y, leftEye.x - rightEye.x) * 180 / Math.PI;
 // Measure in the face's own axes so a tilted head is not mistaken for a turned one.
 const angle = -roll * Math.PI / 180, cos = Math.cos(angle), sin = Math.sin(angle), origin = mid(rightEye, leftEye);
 const level = point => ({x: origin.x + (point.x - origin.x) * cos - (point.y - origin.y) * sin,
  y: origin.y + (point.x - origin.x) * sin + (point.y - origin.y) * cos});
 const nose = level(points[30]), outerRight = level(points[36]), outerLeft = level(points[45]);
 const eyes = level(mid(rightEye, leftEye)), mouth = level(mid(points[48], points[54]));
 const span = outerLeft.x - outerRight.x, height = mouth.y - eyes.y;
 if (span <= 0 || height <= 0) return null;
 const yaw = ((nose.x - outerRight.x) - (outerLeft.x - nose.x)) / span;
 const pitch = (nose.y - eyes.y) / height;
 return {yaw, pitch, roll};
}

/** The five angles of a registration, in capture order. */
export const POSES = [
 {key: 'FRONT', label: 'Nhìn thẳng', instruction: 'Nhìn thẳng vào camera', arrow: null},
 {key: 'LEFT', label: 'Quay trái', instruction: 'Từ từ quay mặt sang trái', arrow: 'left'},
 {key: 'RIGHT', label: 'Quay phải', instruction: 'Từ từ quay mặt sang phải', arrow: 'right'},
 {key: 'UP', label: 'Ngẩng lên', instruction: 'Hơi ngẩng mặt lên', arrow: 'up'},
 {key: 'DOWN', label: 'Cúi xuống', instruction: 'Hơi cúi mặt xuống', arrow: 'down'}
];
export const poseLabel = key => POSES.find(pose => pose.key === key)?.label || 'Ảnh chân dung';

export const POSE_LIMITS = {
 frontYaw: 0.12,      // |yaw| for the frontal capture (≈ 10°)
 maxRoll: 14,         // degrees of head tilt accepted
 turnYaw: 0.17,       // left/right: at least ≈ 16° away from the frontal yaw
 maxYaw: 0.75,        // beyond this the landmarks (and descriptors) become unreliable
 nod: 0.05,           // up/down: nose position moves this much from the frontal value (≈ 7°)
 maxNod: 0.3,
 sideYawDuringNod: 0.2
};

/**
 * Whether the current head pose satisfies a capture target. `baseline` is the pose measured at the frontal
 * capture (null while capturing the front itself). Returns {ok, hint, progress 0…1}.
 */
export function poseCheck(target, pose, baseline, limits = POSE_LIMITS) {
 if (!pose) return {ok: false, hint: 'Chưa thấy rõ khuôn mặt', progress: 0};
 if (Math.abs(pose.roll) > limits.maxRoll) return {ok: false, hint: 'Giữ đầu thẳng, không nghiêng sang bên', progress: 0};
 const base = baseline || {yaw: 0, pitch: pose.pitch};
 const turn = pose.yaw - base.yaw, nod = pose.pitch - base.pitch;
 const clamp = value => Math.max(0, Math.min(1, value));
 switch (target) {
  case 'FRONT': {
   const ok = Math.abs(pose.yaw) <= limits.frontYaw;
   return {ok, hint: ok ? 'Giữ yên…' : 'Nhìn thẳng vào camera', progress: clamp(1 - (Math.abs(pose.yaw) - limits.frontYaw) / limits.turnYaw)};
  }
  case 'LEFT':
  case 'RIGHT': {
   const wanted = target === 'LEFT' ? turn : -turn;
   if (wanted > limits.maxYaw) return {ok: false, hint: 'Quay ít lại một chút', progress: 1};
   if (wanted < -limits.turnYaw / 2) return {ok: false, hint: target === 'LEFT' ? 'Bạn đang quay sang phải, hãy quay sang trái' : 'Bạn đang quay sang trái, hãy quay sang phải', progress: 0};
   const ok = wanted >= limits.turnYaw;
   return {ok, hint: ok ? 'Giữ yên…' : target === 'LEFT' ? 'Quay thêm sang trái' : 'Quay thêm sang phải', progress: clamp(wanted / limits.turnYaw)};
  }
  case 'UP':
  case 'DOWN': {
   if (Math.abs(turn) > limits.sideYawDuringNod) return {ok: false, hint: 'Giữ mặt hướng thẳng, chỉ ngẩng hoặc cúi', progress: 0};
   const wanted = target === 'UP' ? -nod : nod;
   if (wanted > limits.maxNod) return {ok: false, hint: target === 'UP' ? 'Ngẩng ít lại một chút' : 'Cúi ít lại một chút', progress: 1};
   const ok = wanted >= limits.nod;
   return {ok, hint: ok ? 'Giữ yên…' : target === 'UP' ? 'Ngẩng mặt lên thêm' : 'Cúi mặt xuống thêm', progress: clamp(wanted / limits.nod)};
  }
  default: return {ok: false, hint: '', progress: 0};
 }
}

/**
 * Framing rules before any angle is accepted: one face, inside the oval, at a usable distance, lit and sharp
 * enough. `frame` holds the video size; `face` has box, score and optional brightness (0–255).
 */
export function framingCheck(face, frame, {faces = 1, minScore = 0.6, minWidth = 0.24, maxWidth = 0.72} = {}) {
 if (!face || faces === 0) return {ok: false, code: 'none', hint: 'Đưa khuôn mặt vào khung oval'};
 if (faces > 1) return {ok: false, code: 'many', hint: 'Chỉ một người trong khung hình'};
 const width = face.box.width / frame.width;
 if (width < minWidth) return {ok: false, code: 'far', hint: 'Lại gần camera hơn'};
 if (width > maxWidth) return {ok: false, code: 'near', hint: 'Lùi ra xa camera một chút'};
 const centerX = (face.box.x + face.box.width / 2) / frame.width, centerY = (face.box.y + face.box.height / 2) / frame.height;
 if (Math.abs(centerX - 0.5) > 0.17 || Math.abs(centerY - 0.5) > 0.2) return {ok: false, code: 'offcenter', hint: 'Đưa khuôn mặt vào giữa khung oval'};
 if (Number.isFinite(face.brightness) && face.brightness < 55) return {ok: false, code: 'dark', hint: 'Thiếu sáng, hãy đứng chỗ sáng hơn'};
 if (Number.isFinite(face.brightness) && face.brightness > 225) return {ok: false, code: 'bright', hint: 'Quá chói, tránh đứng ngược sáng'};
 if (face.score < minScore) return {ok: false, code: 'unclear', hint: 'Giữ yên để camera lấy nét'};
 return {ok: true, code: 'ok', hint: ''};
}

/**
 * How many people are really in front of the camera: faces at least `ratio` times as wide as the main face.
 * Small faces far in the background (people walking past, posters) are ignored.
 */
export function prominentFaces(faces, main, ratio = 0.6) {
 if (!main || !Array.isArray(faces)) return 0;
 return faces.filter(face => face === main || face.box.width >= main.box.width * ratio).length;
}

/** Intersection over union of two boxes {x, y, width, height}: 1 for the same box, 0 when they do not touch. */
export function overlap(first, second) {
 if (!first || !second) return 0;
 const width = Math.min(first.x + first.width, second.x + second.width) - Math.max(first.x, second.x);
 const height = Math.min(first.y + first.height, second.y + second.height) - Math.max(first.y, second.y);
 if (width <= 0 || height <= 0) return 0;
 const shared = width * height;
 return shared / (first.width * first.height + second.width * second.height - shared);
}

/**
 * The detection among `faces` that is the face being tracked at `box` (largest overlap), or null when none
 * overlaps enough. Used when a frame is analysed again, so a bigger face elsewhere is never taken by mistake.
 */
export function sameFace(faces, box, minOverlap = 0.3) {
 let best = null, bestOverlap = minOverlap;
 for (const face of faces || []) {
  const value = overlap(face.box, box);
  if (value >= bestOverlap) {best = face; bestOverlap = value;}
 }
 return best;
}

/** True when the face has not moved more than `tolerance` (fraction of the frame width) since the last frame. */
export function steady(previous, current, frameWidth, tolerance = 0.03) {
 if (!previous || !current || !frameWidth) return false;
 const dx = (previous.x + previous.width / 2) - (current.x + current.width / 2);
 const dy = (previous.y + previous.height / 2) - (current.y + current.height / 2);
 const size = Math.abs(previous.width - current.width);
 return Math.hypot(dx, dy) <= tolerance * frameWidth && size <= tolerance * frameWidth;
}

/** Element-wise mean of several descriptors of the same face: steadier than any single frame. */
export function averageDescriptor(descriptors) {
 const usable = descriptors.filter(item => Array.isArray(item) && item.length);
 if (!usable.length) return null;
 const length = usable[0].length;
 const sum = new Array(length).fill(0);
 for (const descriptor of usable) for (let index = 0; index < length; index++) sum[index] += descriptor[index];
 return sum.map(value => value / usable.length);
}

/** The check-in scanners only send near-frontal faces: side views match less reliably. */
export function frontalEnough(pose, {maxYaw = 0.3, maxRoll = 18} = {}) {
 return Boolean(pose) && Math.abs(pose.yaw) <= maxYaw && Math.abs(pose.roll) <= maxRoll;
}
