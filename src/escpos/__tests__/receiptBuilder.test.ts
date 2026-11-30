import { createReceipt, wrapText } from '../receiptBuilder';
import type { ReceiptLayout } from '../types';

const NARROW: ReceiptLayout = { charsPerLine: 32, dotsPerLine: 384 };
const WIDE: ReceiptLayout = { charsPerLine: 48, dotsPerLine: 576 };
const HEADER = [0x1b, 0x40, 0x1b, 0x74, 0x00];

const ascii = (text: string) => Array.from(Buffer.from(text, 'ascii'));
const body = (bytes: Uint8Array) => Array.from(bytes).slice(HEADER.length);
const printedText = (bytes: Uint8Array) => Buffer.from(body(bytes)).toString('latin1');

describe('createReceipt', () => {
  it('starts with initialise and the CP437 code page', () => {
    expect(Array.from(createReceipt(NARROW).build())).toEqual(HEADER);
  });

  it('emits alignment, bold and size commands', () => {
    const bytes = createReceipt(NARROW).align('center').bold(true).size(2).size(1).bold(false).align('right').build();
    expect(body(bytes)).toEqual([
      0x1b, 0x61, 1, 0x1b, 0x45, 1, 0x1d, 0x21, 0x11, 0x1d, 0x21, 0x00, 0x1b, 0x45, 0, 0x1b, 0x61, 2,
    ]);
  });

  it('pads rows to the full line width', () => {
    expect(printedText(createReceipt(NARROW).row('Total', 'GHS 12.00').build())).toBe(
      `Total${' '.repeat(32 - 5 - 9)}GHS 12.00\n`,
    );
    expect(printedText(createReceipt(WIDE).row('Total', '12.00').build())).toHaveLength(49);
  });

  it('wraps a long row label under the first line', () => {
    const text = printedText(createReceipt(NARROW).row('Chicken shawarma with extra cheese', '45.00').build());
    const [first, second] = text.split('\n');
    expect(first).toHaveLength(32);
    expect(first.endsWith(' 45.00')).toBe(true);
    expect(second.length).toBeGreaterThan(0);
  });

  it('counts caller substitutions when padding', () => {
    const receipt = createReceipt(NARROW, { substitutions: [[/₵ ?/g, 'GHS ']] });
    expect(printedText(receipt.row('Paid', '₵ 5.00').build())).toBe(
      `Paid${' '.repeat(32 - 4 - 8)}GHS 5.00\n`,
    );
  });

  it('splits columns by weight and fills the line', () => {
    const text = printedText(
      createReceipt(NARROW)
        .columns([
          { text: 'Item', weight: 3 },
          { text: 'Qty', weight: 1, align: 'right' },
          { text: 'Amount', weight: 2, align: 'right' },
        ])
        .build(),
    );
    expect(text).toHaveLength(33);
    expect(text.startsWith('Item')).toBe(true);
    expect(text.trimEnd().endsWith('Amount')).toBe(true);
  });

  it('halves the line width for double-size text', () => {
    const text = printedText(createReceipt(NARROW).size(2).divider().build()).slice(3);
    expect(text).toBe(`${'-'.repeat(16)}\n`);
  });

  it('sends the cut command on every printer', () => {
    expect(body(createReceipt(WIDE).cut().build())).toEqual([0x1b, 0x69]);
    expect(body(createReceipt(NARROW).cut().build())).toEqual([0x1b, 0x69]);
  });

  it('clamps feed lines', () => {
    expect(body(createReceipt(NARROW).feed(0).feed(999).build())).toEqual([0x1b, 0x64, 1, 0x1b, 0x64, 255]);
  });

  it('writes raster images in bands of at most 255 rows', () => {
    const raster = { widthBytes: 2, height: 300, data: new Uint8Array(600).fill(0xaa) };
    const bytes = body(createReceipt(NARROW).image(raster).build());
    expect(bytes.slice(0, 8)).toEqual([0x1d, 0x76, 0x30, 0x00, 2, 0, 255, 0]);
    const secondBand = 8 + 255 * 2;
    expect(bytes.slice(secondBand, secondBand + 8)).toEqual([0x1d, 0x76, 0x30, 0x00, 2, 0, 45, 0]);
    expect(bytes).toHaveLength(8 + 510 + 8 + 90);
  });

  it('prints plain lines followed by a line feed', () => {
    expect(body(createReceipt(NARROW).line('Hi').build())).toEqual([...ascii('Hi'), 0x0a]);
  });
});

describe('wrapText', () => {
  it('wraps on word boundaries', () => {
    expect(wrapText('one two three', 7)).toEqual(['one two', 'three']);
  });

  it('hard-splits words longer than the line', () => {
    expect(wrapText('abcdefghij', 4)).toEqual(['abcd', 'efgh', 'ij']);
  });

  it('keeps explicit line breaks and blank lines', () => {
    expect(wrapText('a\n\nb', 10)).toEqual(['a', '', 'b']);
  });
});
