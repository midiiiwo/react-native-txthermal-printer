import { encodeCp437, toPrintableText, type TextSubstitution } from './encoding';
import type { MonochromeRaster, ReceiptLayout } from './types';

const ESC = 0x1b;
const GS = 0x1d;
const LF = 0x0a;
const MAX_RASTER_BAND_ROWS = 255;
const MAX_FEED_LINES = 255;

export type TextAlign = 'left' | 'center' | 'right';
export type TextSize = 1 | 2;

export interface ReceiptColumn {
  text: string;
  weight?: number;
  align?: TextAlign;
}

export interface ReceiptOptions {
  substitutions?: readonly TextSubstitution[];
}

const ALIGN_CODES: Record<TextAlign, number> = { left: 0, center: 1, right: 2 };

const littleEndianWord = (value: number): [number, number] => [value % 256, Math.floor(value / 256) % 256];

const fit = (text: string, width: number, align: TextAlign = 'left'): string => {
  const characters = [...text].slice(0, width);
  const padding = width - characters.length;
  if (align === 'right') return ' '.repeat(padding) + characters.join('');
  if (align === 'center') {
    const before = Math.floor(padding / 2);
    return ' '.repeat(before) + characters.join('') + ' '.repeat(padding - before);
  }
  return characters.join('') + ' '.repeat(padding);
};

export const wrapText = (text: string, width: number, substitutions: readonly TextSubstitution[] = []): string[] => {
  const limit = Math.max(1, width);
  return toPrintableText(text, substitutions)
    .split('\n')
    .flatMap(paragraph => {
      const lines: string[] = [];
      let current: string[] = [];
      for (const word of paragraph.split(' ')) {
        let remaining = [...word];
        while (remaining.length > 0) {
          const spaceNeeded = current.length > 0 ? 1 : 0;
          const available = limit - current.length - spaceNeeded;
          if (remaining.length <= available) {
            if (spaceNeeded) current.push(' ');
            current.push(...remaining);
            remaining = [];
          } else if (current.length > 0) {
            lines.push(current.join(''));
            current = [];
          } else {
            lines.push(remaining.slice(0, limit).join(''));
            remaining = remaining.slice(limit);
          }
        }
      }
      lines.push(current.join(''));
      return lines;
    });
};

export class ReceiptBuilder {
  private readonly bytes: number[] = [];
  private textSize: TextSize = 1;
  private readonly substitutions: readonly TextSubstitution[];

  constructor(
    private readonly layout: ReceiptLayout,
    options: ReceiptOptions = {},
  ) {
    this.substitutions = options.substitutions ?? [];
    this.push(ESC, 0x40, ESC, 0x74, 0x00);
  }

  get lineWidth(): number {
    return Math.floor(this.layout.charsPerLine / this.textSize);
  }

  align(alignment: TextAlign): this {
    return this.push(ESC, 0x61, ALIGN_CODES[alignment]);
  }

  bold(enabled: boolean): this {
    return this.push(ESC, 0x45, enabled ? 1 : 0);
  }

  size(size: TextSize): this {
    this.textSize = size;
    return this.push(GS, 0x21, size === 2 ? 0x11 : 0x00);
  }

  line(text = ''): this {
    wrapText(text, this.lineWidth, this.substitutions).forEach(segment => this.pushLine(segment));
    return this;
  }

  row(left: string, right: string): this {
    const width = this.lineWidth;
    const rightText = this.charactersOf(right).slice(0, width).join('');
    const leftWidth = width - rightText.length - 1;
    if (leftWidth < 1) {
      return this.line(left).pushLine(fit(rightText, width, 'right'));
    }
    const [first, ...rest] = wrapText(left, leftWidth, this.substitutions);
    this.pushLine(`${fit(first, leftWidth)} ${rightText}`);
    rest.forEach(segment => this.pushLine(segment));
    return this;
  }

  columns(columns: readonly ReceiptColumn[]): this {
    if (columns.length === 0) return this;
    const available = this.lineWidth - (columns.length - 1);
    const totalWeight = columns.reduce((sum, column) => sum + (column.weight ?? 1), 0);
    const widths = columns.map(column => Math.floor(((column.weight ?? 1) / totalWeight) * available));
    widths[widths.length - 1] += available - widths.reduce((sum, width) => sum + width, 0);
    return this.pushLine(
      columns.map((column, index) => fit(this.printable(column.text), widths[index], column.align)).join(' '),
    );
  }

  divider(character = '-'): this {
    return this.pushLine(this.printable(character).repeat(this.lineWidth).slice(0, this.lineWidth));
  }

  feed(lines = 1): this {
    return this.push(ESC, 0x64, Math.min(Math.max(Math.round(lines), 1), MAX_FEED_LINES));
  }

  cut(): this {
    return this.push(ESC, 0x69);
  }

  image(raster: MonochromeRaster): this {
    const { widthBytes, height, data } = raster;
    for (let top = 0; top < height; top += MAX_RASTER_BAND_ROWS) {
      const rows = Math.min(MAX_RASTER_BAND_ROWS, height - top);
      this.push(GS, 0x76, 0x30, 0x00, ...littleEndianWord(widthBytes), ...littleEndianWord(rows));
      this.pushBytes(data.subarray(top * widthBytes, (top + rows) * widthBytes));
    }
    return this;
  }

  build(): Uint8Array {
    return Uint8Array.from(this.bytes);
  }

  private printable(text: string): string {
    return toPrintableText(text, this.substitutions);
  }

  private charactersOf(text: string): string[] {
    return [...this.printable(text)];
  }

  private pushLine(text: string): this {
    this.pushBytes(encodeCp437(text));
    return this.push(LF);
  }

  private pushBytes(values: Uint8Array): this {
    values.forEach(value => this.bytes.push(value));
    return this;
  }

  private push(...values: number[]): this {
    this.bytes.push(...values);
    return this;
  }
}

export const createReceipt = (layout: ReceiptLayout, options: ReceiptOptions = {}): ReceiptBuilder =>
  new ReceiptBuilder(layout, options);
