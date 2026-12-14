'use strict';
const fragments = [];
async function scanNative(id) {
  const image = new Image();
  image.src = 'data:image/jpeg;base64,' + fragments.join('');
  fragments.length = 0;
  try {
    await image.decode();
    const canvas = document.createElement('canvas');
    canvas.width = image.naturalWidth;
    canvas.height = image.naturalHeight;
    canvas.getContext('2d', {willReadFrequently: true}).drawImage(image, 0, 0);
    const lines = (await recognize(canvas)).filter(line => /[a-z]/i.test(line.text));
    NativeOcr.result(id, JSON.stringify(lines.slice(0, 300).map(line => line.text)), false);
  } catch (error) {
    console.error(error);
    NativeOcr.result(id, '[]', true);
  }
}
