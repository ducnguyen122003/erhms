// Face detection and 128-value descriptors in the browser (face-api.js on TensorFlow.js).
// The library and its weights (~7 MB) load on first use only, so other screens stay light.
const MODEL_URL = '/face-models';
let loading = null;
let activeBackend = '';

/** 'webgl' (GPU, fast) or 'cpu' (no hardware acceleration: roughly 1–3 s per scan). */
export const faceEngineBackend = () => activeBackend;

export function loadFaceEngine() {
 loading ??= (async () => {
  const faceapi = await import('@vladmandic/face-api');
  // Choose explicitly: WebGL when the GPU allows it, otherwise plain CPU.
  // The WASM backend is skipped on purpose because its .wasm binaries are not bundled.
  let gpu = false;
  try {gpu = await faceapi.tf.setBackend('webgl');} catch {gpu = false;}
  if (!gpu) await faceapi.tf.setBackend('cpu');
  await faceapi.tf.ready();
  activeBackend = faceapi.tf.getBackend();
  await Promise.all([
   faceapi.nets.tinyFaceDetector.loadFromUri(MODEL_URL),
   faceapi.nets.faceLandmark68Net.loadFromUri(MODEL_URL),
   faceapi.nets.faceRecognitionNet.loadFromUri(MODEL_URL)
  ]);
  return faceapi;
 })().catch(cause => {
  loading = null;
  throw new Error('Không tải được mô hình nhận diện khuôn mặt. Kiểm tra kết nối rồi tải lại trang. (' + (cause?.message || cause) + ')');
 });
 return loading;
}

/** Detects every face with landmarks and descriptor. Boxes are in the input's pixel coordinates. */
export async function analyzeFaces(faceapi, input, {inputSize = 416, scoreThreshold = 0.5} = {}) {
 const options = new faceapi.TinyFaceDetectorOptions({inputSize, scoreThreshold});
 const results = await faceapi.detectAllFaces(input, options).withFaceLandmarks().withFaceDescriptors();
 return results.map(result => {
  const {x, y, width, height} = result.detection.box;
  return {box: {x, y, width, height}, score: result.detection.score, descriptor: Array.from(result.descriptor)};
 });
}

/**
 * Still photos vary a lot in face size (close-up selfies vs. group photos) and the tiny detector is sensitive
 * to that: try several detector scales, keep the clearest one, then compute descriptors once at that scale.
 */
export async function analyzePhoto(faceapi, input) {
 let best = null;
 for (const inputSize of [416, 320, 224, 608]) {
  const faces = await faceapi.detectAllFaces(input, new faceapi.TinyFaceDetectorOptions({inputSize, scoreThreshold: 0.3}));
  const score = Math.max(0, ...faces.map(face => face.score));
  if (faces.length && (!best || score > best.score)) best = {inputSize, score};
  if (best?.score >= 0.7) break;
 }
 if (!best) return [];
 return analyzeFaces(faceapi, input, {inputSize: best.inputSize, scoreThreshold: Math.min(0.5, best.score - 0.01)});
}

/** A square JPEG crop around the face (with margin), small enough to store with the descriptor. */
export function cropFace(source, box, {size = 192, margin = 0.35, quality = 0.86} = {}) {
 const sourceWidth = source.videoWidth || source.naturalWidth || source.width;
 const sourceHeight = source.videoHeight || source.naturalHeight || source.height;
 const side = Math.min(Math.max(box.width, box.height) * (1 + margin * 2), sourceWidth, sourceHeight);
 const centerX = box.x + box.width / 2, centerY = box.y + box.height / 2;
 const left = Math.min(Math.max(0, centerX - side / 2), sourceWidth - side);
 const top = Math.min(Math.max(0, centerY - side / 2), sourceHeight - side);
 const canvas = document.createElement('canvas');
 canvas.width = canvas.height = size;
 canvas.getContext('2d').drawImage(source, left, top, side, side, 0, 0, size, size);
 return canvas.toDataURL('image/jpeg', quality);
}

/** Reads an image file into a canvas no larger than maxSide (keeps detection fast on phone photos). */
export async function imageFileToCanvas(file, maxSide = 1280) {
 if (!file.type.startsWith('image/')) throw new Error('Tệp không phải là ảnh.');
 if (file.size > 15 * 1024 * 1024) throw new Error('Ảnh vượt quá 15 MB.');
 const url = URL.createObjectURL(file);
 try {
  const image = await new Promise((resolve, reject) => {
   const element = new Image();
   element.onload = () => resolve(element);
   element.onerror = () => reject(new Error('Không đọc được ảnh. Hãy dùng ảnh JPG hoặc PNG.'));
   element.src = url;
  });
  const scale = Math.min(1, maxSide / Math.max(image.naturalWidth, image.naturalHeight));
  const canvas = document.createElement('canvas');
  canvas.width = Math.round(image.naturalWidth * scale);
  canvas.height = Math.round(image.naturalHeight * scale);
  canvas.getContext('2d').drawImage(image, 0, 0, canvas.width, canvas.height);
  return canvas;
 } finally {
  URL.revokeObjectURL(url);
 }
}

/** Draws scanner-style corner brackets for each face on the overlay canvas (same size as the video). */
export function drawFaceFrames(canvas, video, frames) {
 if (!canvas || !video?.videoWidth) return;
 if (canvas.width !== video.videoWidth || canvas.height !== video.videoHeight) {
  canvas.width = video.videoWidth;
  canvas.height = video.videoHeight;
 }
 const context = canvas.getContext('2d');
 context.clearRect(0, 0, canvas.width, canvas.height);
 for (const {box, color} of frames) {
  const corner = Math.max(14, Math.min(box.width, box.height) * 0.22);
  context.strokeStyle = color;
  context.lineWidth = Math.max(3, canvas.width / 160);
  context.lineCap = 'round';
  context.beginPath();
  for (const [x, y, dx, dy] of [[box.x, box.y, 1, 1], [box.x + box.width, box.y, -1, 1], [box.x, box.y + box.height, 1, -1], [box.x + box.width, box.y + box.height, -1, -1]]) {
   context.moveTo(x + dx * corner, y);
   context.lineTo(x, y);
   context.lineTo(x, y + dy * corner);
  }
  context.stroke();
 }
}
