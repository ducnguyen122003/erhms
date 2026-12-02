// Scanner-style sounds generated with Web Audio (no audio files needed).
// Browsers only allow sound after a user gesture, so call unlockSound() from a click handler first.
let context = null;

function audio() {
 const AudioContext = window.AudioContext || window.webkitAudioContext;
 if (!AudioContext) return null;
 context ??= new AudioContext();
 if (context.state === 'suspended') context.resume().catch(() => {});
 return context;
}

export function unlockSound() {
 audio();
}

function tone(output, {frequency, start, duration, type = 'square', volume = 0.1}) {
 const oscillator = output.createOscillator(), gain = output.createGain();
 oscillator.type = type;
 oscillator.frequency.setValueAtTime(frequency, start);
 gain.gain.setValueAtTime(0.0001, start);
 gain.gain.exponentialRampToValueAtTime(volume, start + 0.006);
 gain.gain.setValueAtTime(volume, start + Math.max(0.01, duration - 0.025));
 gain.gain.exponentialRampToValueAtTime(0.0001, start + duration);
 oscillator.connect(gain).connect(output.destination);
 oscillator.start(start);
 oscillator.stop(start + duration + 0.02);
}

/** One short high "beep", like a barcode scanner accepting a code. */
export function playBeep() {
 const output = audio();
 if (output) tone(output, {frequency: 2400, start: output.currentTime, duration: 0.14, volume: 0.08});
}

/** Low double buzz for a face that cannot be accepted. */
export function playError() {
 const output = audio();
 if (!output) return;
 const start = output.currentTime;
 tone(output, {frequency: 240, start, duration: 0.14, type: 'sawtooth', volume: 0.07});
 tone(output, {frequency: 190, start: start + 0.18, duration: 0.18, type: 'sawtooth', volume: 0.07});
}

/** Soft tick when the camera captures a registration sample. */
export function playCapture() {
 const output = audio();
 if (output) tone(output, {frequency: 1500, start: output.currentTime, duration: 0.05, type: 'sine', volume: 0.12});
}
