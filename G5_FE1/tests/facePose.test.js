import test from 'node:test';
import assert from 'node:assert/strict';
import {POSES, averageDescriptor, framingCheck, frontalEnough, headPose, overlap, poseCheck, prominentFaces, sameFace, steady} from '../src/screens/face/facePose.js';

// A generic 3D face (image axes: x right, y down, z towards the camera), as used for head-pose estimation.
const MODEL = {30: [0, 0, 0], 8: [0, 330, -65], 36: [-225, -170, -135], 39: [-90, -165, -125],
 42: [90, -165, -125], 45: [225, -170, -135], 48: [-150, 150, -125], 54: [150, 150, -125]};
const rad = degrees => degrees * Math.PI / 180;

/** 68 landmarks of the model turned by yaw (subject's left positive), pitch (down positive) and roll, in pixels. */
function face({yaw = 0, pitch = 0, roll = 0, scale = 0.4, cx = 320, cy = 240} = {}) {
 const points = Array.from({length: 68}, () => ({x: cx, y: cy}));
 for (const [index, [x0, y0, z0]] of Object.entries(MODEL)) {
  let x = x0 * Math.cos(rad(yaw)) + z0 * Math.sin(rad(yaw)), z = -x0 * Math.sin(rad(yaw)) + z0 * Math.cos(rad(yaw)), y = y0;
  [y, z] = [y * Math.cos(rad(pitch)) + z * Math.sin(rad(pitch)), -y * Math.sin(rad(pitch)) + z * Math.cos(rad(pitch))];
  [x, y] = [x * Math.cos(rad(roll)) - y * Math.sin(rad(roll)), x * Math.sin(rad(roll)) + y * Math.cos(rad(roll))];
  points[index] = {x: cx + x * scale, y: cy + y * scale};
 }
 return points;
}

test('a face looking at the camera has no yaw and its nose about halfway between eyes and mouth', () => {
 const pose = headPose(face());
 assert.ok(Math.abs(pose.yaw) < 0.01);
 assert.ok(Math.abs(pose.roll) < 0.01);
 assert.ok(pose.pitch > 0.45 && pose.pitch < 0.6, String(pose.pitch));
 assert.equal(poseCheck('FRONT', pose, null).ok, true);
});

test('turning to the subject\'s left gives positive yaw and is accepted only for the left angle', () => {
 const front = headPose(face());
 const left = headPose(face({yaw: 25}));
 assert.ok(left.yaw > 0.2, String(left.yaw));
 assert.equal(poseCheck('LEFT', left, front).ok, true);
 assert.equal(poseCheck('FRONT', left, null).ok, false);
 assert.match(poseCheck('RIGHT', left, front).hint, /hãy quay sang phải/);
 const right = headPose(face({yaw: -25}));
 assert.equal(poseCheck('RIGHT', right, front).ok, true);
 assert.equal(poseCheck('LEFT', right, front).ok, false);
});

test('a small turn asks for more and an extreme turn asks for less', () => {
 const front = headPose(face());
 const slight = poseCheck('LEFT', headPose(face({yaw: 8})), front);
 assert.equal(slight.ok, false);
 assert.equal(slight.hint, 'Quay thêm sang trái');
 assert.ok(slight.progress > 0 && slight.progress < 1);
 assert.equal(poseCheck('LEFT', headPose(face({yaw: 62})), front).hint, 'Quay ít lại một chút');
});

test('looking up or down is measured against the person\'s own frontal pose', () => {
 const front = headPose(face());
 const up = headPose(face({pitch: -12})), down = headPose(face({pitch: 12}));
 assert.ok(up.pitch < front.pitch && down.pitch > front.pitch);
 assert.equal(poseCheck('UP', up, front).ok, true);
 assert.equal(poseCheck('DOWN', up, front).ok, false);
 assert.equal(poseCheck('DOWN', down, front).ok, true);
 assert.equal(poseCheck('DOWN', headPose(face({pitch: 3})), front).ok, false);
 assert.equal(poseCheck('UP', headPose(face({pitch: -12, yaw: 30})), front).hint, 'Giữ mặt hướng thẳng, chỉ ngẩng hoặc cúi');
});

test('a tilted head is not mistaken for a turned one, but too much tilt is refused', () => {
 const tilted = headPose(face({roll: 9}));
 assert.ok(Math.abs(tilted.roll - 9) < 0.5);
 assert.ok(Math.abs(tilted.yaw) < 0.01);
 assert.equal(poseCheck('FRONT', tilted, null).ok, true);
 assert.equal(poseCheck('FRONT', headPose(face({roll: 22})), null).hint, 'Giữ đầu thẳng, không nghiêng sang bên');
});

test('framing requires one centred face at a usable distance with enough light', () => {
 const frame = {width: 640, height: 480};
 const box = (x, y, width) => ({box: {x, y, width, height: width * 1.2}, score: 0.9, brightness: 120});
 assert.equal(framingCheck(box(240, 160, 200), frame).ok, true);
 assert.equal(framingCheck(null, frame).code, 'none');
 assert.equal(framingCheck(box(240, 160, 200), frame, {faces: 2}).code, 'many');
 assert.equal(framingCheck(box(290, 200, 80), frame).code, 'far');
 assert.equal(framingCheck(box(40, 10, 560), frame).code, 'near');
 assert.equal(framingCheck(box(10, 160, 200), frame).code, 'offcenter');
 assert.equal(framingCheck({...box(240, 160, 200), brightness: 30}, frame).code, 'dark');
 assert.equal(framingCheck({...box(240, 160, 200), score: 0.4}, frame).code, 'unclear');
});

test('only people close to the camera count as extra faces', () => {
 const face = width => ({box: {x: 0, y: 0, width, height: width}});
 const main = face(220), passerby = face(70), neighbour = face(160);
 assert.equal(prominentFaces([main, passerby], main), 1);
 assert.equal(prominentFaces([passerby, main, neighbour], main), 2);
 assert.equal(prominentFaces([], null), 0);
});

test('a re-analysed frame keeps the tracked face even when a bigger one appears beside it', () => {
 const tracked = {x: 216, y: 131, width: 180, height: 189};
 const own = {box: {x: 204, y: 133, width: 219, height: 196}}, beside = {box: {x: 427, y: 69, width: 236, height: 229}};
 assert.equal(overlap(tracked, tracked), 1);
 assert.equal(overlap(tracked, beside.box), 0);
 assert.equal(sameFace([beside, own], tracked), own);
 assert.equal(sameFace([beside], tracked), null);
});

test('steadiness, descriptor averaging and the frontal gate used by the scanners', () => {
 assert.equal(steady({x: 100, y: 100, width: 200, height: 240}, {x: 106, y: 102, width: 202, height: 242}, 640), true);
 assert.equal(steady({x: 100, y: 100, width: 200, height: 240}, {x: 160, y: 100, width: 200, height: 240}, 640), false);
 assert.deepEqual(averageDescriptor([[0, 2], [2, 4]]), [1, 3]);
 assert.equal(averageDescriptor([]), null);
 assert.equal(frontalEnough(headPose(face({yaw: 10}))), true);
 assert.equal(frontalEnough(headPose(face({yaw: 40}))), false);
 assert.deepEqual(POSES.map(pose => pose.key), ['FRONT', 'LEFT', 'RIGHT', 'UP', 'DOWN']);
});
