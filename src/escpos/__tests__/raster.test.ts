import { toMonochromeRaster } from '../raster';

const image = (width: number, height: number, level: number) => ({
  width,
  height,
  pixels: new Uint8Array(width * height).fill(level),
});

describe('toMonochromeRaster', () => {
  it('packs black pixels most-significant bit first', () => {
    const raster = toMonochromeRaster(image(8, 1, 0));
    expect(raster).toEqual({ widthBytes: 1, height: 1, data: Uint8Array.from([0xff]) });
  });

  it('leaves white pixels unset', () => {
    expect(Array.from(toMonochromeRaster(image(16, 2, 255)).data)).toEqual([0, 0, 0, 0]);
  });

  it('pads rows to a whole number of bytes', () => {
    const raster = toMonochromeRaster(image(10, 1, 0));
    expect(raster.widthBytes).toBe(2);
    expect(Array.from(raster.data)).toEqual([0xff, 0xc0]);
  });

  it('dithers mid grey to roughly half coverage', () => {
    const raster = toMonochromeRaster(image(64, 64, 128));
    const blackDots = Array.from(raster.data).reduce(
      (sum, byte) => sum + [...byte.toString(2)].filter(bit => bit === '1').length,
      0,
    );
    expect(blackDots / (64 * 64)).toBeGreaterThan(0.4);
    expect(blackDots / (64 * 64)).toBeLessThan(0.6);
  });

  it('rejects pixel buffers that do not match the dimensions', () => {
    expect(() => toMonochromeRaster({ width: 4, height: 4, pixels: new Uint8Array(3) })).toThrow();
  });
});
