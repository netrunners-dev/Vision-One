// Turns the raw 160x80 RGB565 frames from the UI host test into one PNG sheet.
import fs from 'node:fs';
import zlib from 'node:zlib';
const [, , input, output] = process.argv;
const raw = fs.readFileSync(input);
const W = 160, H = 80, scale = 3, gap = 12, columns = 3;
const count = raw.length / (W * H * 2), rows = Math.ceil(count / columns);
const w = columns * (W * scale + gap) + gap, h = rows * (H * scale + gap) + gap;
const image = Buffer.alloc((w * 3 + 1) * h, 90);
for (let y = 0; y < h; y++) image[y * (w * 3 + 1)] = 0;
for (let i = 0; i < count; i++)
  for (let y = 0; y < H * scale; y++)
    for (let x = 0; x < W * scale; x++) {
      const v = raw.readUInt16LE((i * W * H + Math.floor(y / scale) * W + Math.floor(x / scale)) * 2);
      const px = gap + (i % columns) * (W * scale + gap) + x, py = gap + Math.floor(i / columns) * (H * scale + gap) + y;
      image.set([(v >> 11) * 255 / 31, (v >> 5 & 63) * 255 / 63, (v & 31) * 255 / 31], py * (w * 3 + 1) + 1 + px * 3);
    }
const chunk = (type, data) => {
  const body = Buffer.concat([Buffer.from(type), data]), out = Buffer.alloc(body.length + 8);
  out.writeUInt32BE(data.length);
  body.copy(out, 4);
  out.writeUInt32BE(zlib.crc32(body), body.length + 4);
  return out;
};
const header = Buffer.alloc(13);
header.writeUInt32BE(w, 0);
header.writeUInt32BE(h, 4);
header.set([8, 2], 8);
fs.writeFileSync(output, Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', header), chunk('IDAT', zlib.deflateSync(image)), chunk('IEND', Buffer.alloc(0))]));
console.log(`${output}: ${count} screens`);
