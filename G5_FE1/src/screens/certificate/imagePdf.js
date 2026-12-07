/** A one-page PDF showing a JPEG edge to edge. The browser draws the certificate into a JPEG and this wraps it, so the
 * download needs no PDF library. JPEG data goes into the file unchanged (DCTDecode); every other part is plain ASCII. */

/** A4 landscape in PDF points (1/72 inch). */
export const A4_LANDSCAPE = Object.freeze([841.89, 595.28]);

const ascii = text => new TextEncoder().encode(text);

/** PDF text string for any Unicode text: UTF-16BE with a byte order mark, written in hex. */
export function pdfText(value) {
 const text = String(value ?? '');
 let hex = 'FEFF';
 for (let index = 0; index < text.length; index++) hex += text.charCodeAt(index).toString(16).toUpperCase().padStart(4, '0');
 return '<' + hex + '>';
}

/** PDF date in UTC, e.g. D:20261207093000Z. */
export function pdfDate(date) {
 const pad = value => String(value).padStart(2, '0');
 return 'D:' + date.getUTCFullYear() + pad(date.getUTCMonth() + 1) + pad(date.getUTCDate())
  + pad(date.getUTCHours()) + pad(date.getUTCMinutes()) + pad(date.getUTCSeconds()) + 'Z';
}

const points = value => String(Math.round(value * 100) / 100);

/**
 * Builds the PDF bytes.
 * @param {Uint8Array} jpeg baseline JPEG, as canvas.toBlob('image/jpeg') makes it
 * @param {{width:number,height:number,page?:number[],title?:string,created?:Date}} options pixel size of the JPEG
 */
export function imagePdf(jpeg, {width, height, page = A4_LANDSCAPE, title = '', created = new Date()}) {
 if (!(jpeg instanceof Uint8Array) || jpeg.length < 4 || jpeg[0] !== 0xFF || jpeg[1] !== 0xD8) throw new Error('Ảnh chứng chỉ không phải định dạng JPEG.');
 if (!Number.isInteger(width) || !Number.isInteger(height) || width < 1 || height < 1) throw new Error('Kích thước ảnh chứng chỉ không hợp lệ.');
 const [pageWidth, pageHeight] = page.map(points);
 const chunks = [], offsets = [];
 let length = 0;
 const write = part => {
  const bytes = typeof part === 'string' ? ascii(part) : part;
  chunks.push(bytes);
  length += bytes.length;
 };
 const object = (id, dictionary, stream) => {
  offsets[id] = length;
  write(id + ' 0 obj\n' + dictionary + '\n');
  if (stream) { write('stream\n'); write(stream); write('\nendstream\n'); }
  write('endobj\n');
 };
 const content = ascii('q ' + pageWidth + ' 0 0 ' + pageHeight + ' 0 0 cm /Im0 Do Q');

 // The second line marks the file as binary for tools that guess from the first bytes.
 write('%PDF-1.4\n');
 write(new Uint8Array([0x25, 0xE2, 0xE3, 0xCF, 0xD3, 0x0A]));
 object(1, '<< /Type /Catalog /Pages 2 0 R >>');
 object(2, '<< /Type /Pages /Kids [3 0 R] /Count 1 >>');
 object(3, '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ' + pageWidth + ' ' + pageHeight + '] /Resources << /XObject << /Im0 4 0 R >> >> /Contents 5 0 R >>');
 object(4, '<< /Type /XObject /Subtype /Image /Width ' + width + ' /Height ' + height
  + ' /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ' + jpeg.length + ' >>', jpeg);
 object(5, '<< /Length ' + content.length + ' >>', content);
 object(6, '<< /Title ' + pdfText(title) + ' /Producer (BK-VTCMS) /CreationDate (' + pdfDate(created) + ') >>');

 const xref = length;
 // Each cross-reference entry is exactly 20 bytes, including its two-character line end.
 write('xref\n0 7\n0000000000 65535 f \n' + offsets.slice(1).map(offset => String(offset).padStart(10, '0') + ' 00000 n \n').join(''));
 write('trailer\n<< /Size 7 /Root 1 0 R /Info 6 0 R >>\nstartxref\n' + xref + '\n%%EOF\n');

 const pdf = new Uint8Array(length);
 let position = 0;
 for (const chunk of chunks) { pdf.set(chunk, position); position += chunk.length; }
 return pdf;
}
