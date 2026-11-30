export type PrinterTransport = 'bluetooth-classic' | 'ble' | 'network' | 'usb';

export type PaperWidth = 58 | 80;

export interface PrinterProfile {
  id: string;
  brand: string;
  model: string;
  paperWidth: PaperWidth;
  dotsPerLine: number;
  charsPerLine: number;
  transports: readonly PrinterTransport[];
  nameHints: readonly string[];
  setupNote?: string;
}

export interface PrinterSettings {
  profileId: string;
  paperWidth: PaperWidth;
}

export interface ReceiptLayout {
  charsPerLine: number;
  dotsPerLine: number;
}

export interface GrayscaleImage {
  width: number;
  height: number;
  pixels: Uint8Array;
}

export interface MonochromeRaster {
  widthBytes: number;
  height: number;
  data: Uint8Array;
}
