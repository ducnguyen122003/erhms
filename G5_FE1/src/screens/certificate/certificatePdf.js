import certificateCss from './certificate.css?inline';
import {imagePdf} from './imagePdf';

// The certificate is drawn at A4 landscape size (96 px per inch), then at 3x that resolution, about 290 dpi on paper.
const SHEET_WIDTH = 1123;
const SHEET_HEIGHT = Math.round(SHEET_WIDTH * 210 / 297);
const SCALE = 3;
// Text settings the certificate inherits from the page; copied so the file looks like the certificate on screen.
const INHERITED = ['font-family', 'font-size', 'font-weight', 'font-style', 'line-height', 'letter-spacing', 'color',
 'font-synthesis', 'font-kerning', 'font-variant-ligatures', 'text-rendering', '-webkit-font-smoothing'];

/** The certificate as one XHTML block with its own styles, so it renders the same outside the page. */
function certificateMarkup(frame) {
 const computed = getComputedStyle(frame);
 const inherited = INHERITED.map(name => [name, computed.getPropertyValue(name)]).filter(([, value]) => value)
  .map(([name, value]) => name + ':' + value).join(';');
 const root = document.createElement('div');
 root.setAttribute('style', `width:${SHEET_WIDTH}px;height:${SHEET_HEIGHT}px;margin:0;overflow:hidden;background:#fff;${inherited}`);
 const style = document.createElement('style');
 style.textContent = '*,*::before,*::after{box-sizing:border-box}' + certificateCss
  + `.cert-frame{width:${SHEET_WIDTH}px;max-width:none;margin:0}.cert-sheet{border:0;box-shadow:none}`;
 root.append(style, frame.cloneNode(true));
 return new XMLSerializer().serializeToString(root);
}

function loadImage(source) {
 return new Promise((resolve, reject) => {
  const image = new Image();
  image.onload = () => resolve(image);
  image.onerror = () => reject(new Error('Trình duyệt không dựng được hình chứng chỉ. Vui lòng thử lại.'));
  image.src = source;
 });
}

function jpegBlob(canvas) {
 return new Promise((resolve, reject) => canvas.toBlob(blob => blob ? resolve(blob)
  : reject(new Error('Không tạo được hình chứng chỉ. Vui lòng thử lại.')), 'image/jpeg', 0.95));
}

/**
 * A4 landscape PDF of the certificate shown on the page. The certificate is drawn through an SVG image, so the file
 * keeps its layout, seal and QR code without a PDF library or a print dialog.
 * @param {Element} frame the .cert-frame element on screen
 * @param {{title?:string}} options document title stored in the file
 */
export async function certificatePdf(frame, {title = ''} = {}) {
 if (!frame) throw new Error('Chứng chỉ chưa hiển thị xong. Vui lòng thử lại.');
 if (!frame.querySelector('.cert-qr svg')) throw new Error('Mã QR xác minh chưa tạo xong. Vui lòng thử lại sau giây lát.');
 if (document.fonts?.ready) await document.fonts.ready;
 const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${SHEET_WIDTH * SCALE}" height="${SHEET_HEIGHT * SCALE}" viewBox="0 0 ${SHEET_WIDTH} ${SHEET_HEIGHT}">`
  + `<foreignObject x="0" y="0" width="${SHEET_WIDTH}" height="${SHEET_HEIGHT}">${certificateMarkup(frame)}</foreignObject></svg>`;
 const image = await loadImage('data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg));
 const canvas = document.createElement('canvas');
 canvas.width = SHEET_WIDTH * SCALE;
 canvas.height = SHEET_HEIGHT * SCALE;
 const context = canvas.getContext('2d');
 context.fillStyle = '#fff';
 context.fillRect(0, 0, canvas.width, canvas.height);
 context.drawImage(image, 0, 0, canvas.width, canvas.height);
 let jpeg;
 try {
  jpeg = new Uint8Array(await (await jpegBlob(canvas)).arrayBuffer());
 } catch (cause) {
  if (cause?.name === 'SecurityError') throw new Error('Trình duyệt này không cho tạo file PDF từ chứng chỉ. Vui lòng dùng Chrome, Edge hoặc Firefox bản mới.');
  throw cause;
 }
 return new Blob([imagePdf(jpeg, {width: canvas.width, height: canvas.height, title})], {type: 'application/pdf'});
}
