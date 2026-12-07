import test from 'node:test';
import assert from 'node:assert/strict';
import {A4_LANDSCAPE, imagePdf, pdfDate, pdfText} from '../src/screens/certificate/imagePdf.js';

// Every byte value once, so the test sees that binary image data is copied unchanged.
const jpeg = new Uint8Array([0xFF, 0xD8, ...Array.from({length: 256}, (_, value) => value), 0xFF, 0xD9]);
const created = new Date(Date.UTC(2026, 11, 7, 2, 30, 5));
const title = 'Chứng chỉ BKV-2026-00005 - Nguyễn Văn An';
// latin1 maps each byte to one character, so string positions are byte offsets.
const read = pdf => Buffer.from(pdf).toString('latin1');

test('the certificate PDF is one A4 landscape page filled by the JPEG', () => {
 const pdf = imagePdf(jpeg, {width: 3369, height: 2382, title, created});
 const text = read(pdf);
 assert.ok(text.startsWith('%PDF-1.4\n'));
 assert.ok(text.endsWith('%%EOF\n'));
 assert.deepEqual([...A4_LANDSCAPE], [841.89, 595.28]);
 assert.match(text, /\/Type \/Pages \/Kids \[3 0 R\] \/Count 1/);
 assert.match(text, /\/MediaBox \[0 0 841\.89 595\.28\]/);
 assert.match(text, new RegExp(`/Width 3369 /Height 2382 /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${jpeg.length} >>`));
 const image = text.indexOf('stream\n', text.indexOf('4 0 obj\n')) + 'stream\n'.length;
 assert.deepEqual(pdf.subarray(image, image + jpeg.length), jpeg);
 assert.equal(text.slice(image + jpeg.length, image + jpeg.length + 11), '\nendstream\n');
 const drawing = 'q 841.89 0 0 595.28 0 0 cm /Im0 Do Q';
 assert.ok(text.includes(`5 0 obj\n<< /Length ${drawing.length} >>\nstream\n${drawing}\nendstream\n`));
 assert.ok(text.includes(`/Title ${pdfText(title)} /Producer (BK-VTCMS) /CreationDate (D:20261207023005Z)`));
});

test('the cross-reference table points at every object of the PDF', () => {
 const text = read(imagePdf(jpeg, {width: 10, height: 7, title, created}));
 const xref = Number(/startxref\n(\d+)\n%%EOF\n$/.exec(text)[1]);
 assert.ok(text.startsWith('xref\n0 7\n0000000000 65535 f \n', xref));
 const table = text.slice(xref + 'xref\n0 7\n'.length);
 for (let id = 1; id <= 6; id++) {
  const entry = table.slice(id * 20, id * 20 + 20);
  assert.match(entry, /^\d{10} 00000 n \n$/);
  assert.ok(text.startsWith(`${id} 0 obj\n`, Number(entry.slice(0, 10))), `object ${id}`);
 }
 assert.match(text, /trailer\n<< \/Size 7 \/Root 1 0 R \/Info 6 0 R >>/);
});

test('Vietnamese titles are stored as UTF-16 text and dates in UTC', () => {
 // C, h, ứ, n, g
 assert.equal(pdfText('Chứng'), '<FEFF004300681EE9006E0067>');
 assert.equal(pdfText(''), '<FEFF>');
 assert.equal(pdfDate(created), 'D:20261207023005Z');
});

test('only a JPEG with a real pixel size becomes a PDF', () => {
 assert.throws(() => imagePdf(new Uint8Array([0x89, 0x50, 0x4E, 0x47]), {width: 10, height: 10}), /JPEG/);
 assert.throws(() => imagePdf(jpeg, {width: 0, height: 10}), /Kích thước/);
 assert.throws(() => imagePdf(jpeg, {width: 10.5, height: 10}), /Kích thước/);
 assert.throws(() => imagePdf([0xFF, 0xD8, 0xFF, 0xD9], {width: 10, height: 10}), /JPEG/);
});
