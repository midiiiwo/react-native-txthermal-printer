import type { GrayscaleImage, MonochromeRaster } from './types';

const BLACK_THRESHOLD = 128;
const WHITE = 255;

const spreadError = (buffer: Float32Array, index: number, error: number, factor: number) => {
  buffer[index] += (error * factor) / 16;
};

export const toMonochromeRaster = ({ width, height, pixels }: GrayscaleImage): MonochromeRaster => {
  if (width <= 0 || height <= 0 || pixels.length !== width * height) {
    throw new Error(`Invalid grayscale image ${width}x${height} with ${pixels.length} pixels`);
  }

  const widthBytes = Math.ceil(width / 8);
  const data = new Uint8Array(widthBytes * height);
  const levels = Float32Array.from(pixels);

  for (let y = 0; y < height; y += 1) {
    const hasNextRow = y + 1 < height;
    for (let x = 0; x < width; x += 1) {
      const index = y * width + x;
      const level = levels[index];
      const isBlack = level < BLACK_THRESHOLD;
      const error = level - (isBlack ? 0 : WHITE);

      if (isBlack) data[y * widthBytes + Math.floor(x / 8)] += 2 ** (7 - (x % 8));

      if (x + 1 < width) spreadError(levels, index + 1, error, 7);
      if (hasNextRow) {
        if (x > 0) spreadError(levels, index + width - 1, error, 3);
        spreadError(levels, index + width, error, 5);
        if (x + 1 < width) spreadError(levels, index + width + 1, error, 1);
      }
    }
  }

  return { widthBytes, height, data };
};
