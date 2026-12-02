import {useCallback, useEffect, useRef, useState} from 'react';

function cameraError(cause) {
 switch (cause?.name) {
  case 'NotAllowedError':
  case 'SecurityError':
   return 'Trình duyệt đang chặn camera. Bấm biểu tượng camera/ổ khóa trên thanh địa chỉ, chọn "Cho phép" rồi thử lại.';
  case 'NotFoundError':
  case 'OverconstrainedError':
   return 'Không tìm thấy camera. Kiểm tra webcam của laptop hoặc chọn camera khác.';
  case 'NotReadableError':
  case 'AbortError':
   return 'Camera đang được ứng dụng khác sử dụng (Zoom, Teams, Camera…). Hãy đóng ứng dụng đó rồi thử lại.';
  default:
   return 'Không mở được camera: ' + (cause?.message || 'lỗi không xác định') + '.';
 }
}

/** Starts and stops the webcam for a <video> element and always releases it when the screen closes. */
export function useCamera(videoRef) {
 const streamRef = useRef(null);
 const [state, setState] = useState('idle');
 const [error, setError] = useState('');
 const [devices, setDevices] = useState([]);
 const [deviceId, setDeviceId] = useState('');

 const release = useCallback(() => {
  streamRef.current?.getTracks().forEach(track => track.stop());
  streamRef.current = null;
  if (videoRef.current) videoRef.current.srcObject = null;
 }, [videoRef]);

 const stop = useCallback(() => {
  release();
  setState('idle');
 }, [release]);

 const start = useCallback(async (requestedDevice = '') => {
  if (!window.isSecureContext || !navigator.mediaDevices?.getUserMedia) {
   setError('Camera chỉ hoạt động khi mở trang bằng http://localhost hoặc https. Hãy mở hệ thống qua địa chỉ localhost trên laptop.');
   setState('error');
   return false;
  }
  release();
  setState('starting');
  setError('');
  try {
   const size = {width: {ideal: 640}, height: {ideal: 480}};
   const stream = await navigator.mediaDevices.getUserMedia({audio: false,
    video: requestedDevice ? {deviceId: {exact: requestedDevice}, ...size} : {facingMode: 'user', ...size}});
   streamRef.current = stream;
   const video = videoRef.current;
   if (!video) {release(); return false;}
   video.srcObject = stream;
   await video.play();
   const inputs = (await navigator.mediaDevices.enumerateDevices()).filter(device => device.kind === 'videoinput');
   setDevices(inputs.map((device, index) => ({id: device.deviceId, label: device.label || `Camera ${index + 1}`})));
   setDeviceId(stream.getVideoTracks()[0]?.getSettings().deviceId || requestedDevice);
   setState('live');
   return true;
  } catch (cause) {
   release();
   setError(cameraError(cause));
   setState('error');
   return false;
  }
 }, [release, videoRef]);

 useEffect(() => release, [release]);

 return {state, error, devices, deviceId, start, stop, live: state === 'live'};
}
