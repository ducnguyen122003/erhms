import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import basicSsl from '@vitejs/plugin-basic-ssl';

const apiTarget = process.env.API_TARGET || 'http://localhost:8080';
const proxy = { '/api': apiTarget, '/actuator': apiTarget };

// Face recognition weights ship inside @vladmandic/face-api. They are served at /face-models in
// development and copied into dist/face-models on build, so no binary files are committed.
const faceModelDirectory = fileURLToPath(new URL('./node_modules/@vladmandic/face-api/model/', import.meta.url));
const faceModelFiles = ['tiny_face_detector_model', 'face_landmark_68_model', 'face_recognition_model']
  .flatMap(name => [`${name}-weights_manifest.json`, `${name}.bin`]);

function faceModels() {
  return {
    name: 'erhms-face-models',
    configureServer(server) {
      server.middlewares.use('/face-models', (request, response, next) => {
        const file = decodeURIComponent((request.url || '').split('?')[0]).replace(/^\/+/, '');
        if (!faceModelFiles.includes(file)) return next();
        response.setHeader('Content-Type', file.endsWith('.json') ? 'application/json' : 'application/octet-stream');
        response.setHeader('Cache-Control', 'public, max-age=86400');
        fs.createReadStream(path.join(faceModelDirectory, file)).pipe(response);
      });
    },
    generateBundle() {
      for (const file of faceModelFiles) {
        this.emitFile({ type: 'asset', fileName: `face-models/${file}`, source: fs.readFileSync(path.join(faceModelDirectory, file)) });
      }
    }
  };
}

// `npm run dev:https` serves over HTTPS with a self-signed certificate so phones on the same Wi-Fi can open
// https://<laptop-ip>:8082 and use their camera (browsers only allow cameras on HTTPS or localhost).
export default defineConfig(({ mode }) => ({
  plugins: [react(), faceModels(), ...(mode === 'https' ? [basicSsl({ name: 'bk-vtcms-dev' })] : [])],
  server: { port: 8082, strictPort: true, proxy },
  preview: { port: 8082, strictPort: true, proxy }
}));
