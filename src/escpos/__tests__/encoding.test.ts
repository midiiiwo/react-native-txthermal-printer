import { encodeCp437, toPrintableText } from '../encoding';

describe('encodeCp437', () => {
  it('passes ASCII through unchanged', () => {
    expect(Array.from(encodeCp437('Total: 12.00'))).toEqual(Array.from(Buffer.from('Total: 12.00', 'ascii')));
  });

  it('applies caller substitutions before the defaults', () => {
    const cedi = [[/₵ ?/g, 'GHS ']] as const;
    expect(toPrintableText('₵ 12.00', cedi)).toBe('GHS 12.00');
    expect(toPrintableText('₵12.00', cedi)).toBe('GHS 12.00');
    expect(toPrintableText('€5 – ok', [['€', 'EUR ']])).toBe('EUR 5 - ok');
  });

  it('leaves currency signs alone without a substitution', () => {
    expect(Array.from(encodeCp437('₵1'))).toEqual([0x3f, 0x31]);
  });

  it('normalises typographic punctuation', () => {
    expect(toPrintableText('“ok” ‘yes’ a—b • wait… 2×3')).toBe(
      '"ok" \'yes\' a-b * wait... 2x3',
    );
  });

  it('maps accented characters to their CP437 bytes', () => {
    expect(Array.from(encodeCp437('é'))).toEqual([0x82]);
    expect(Array.from(encodeCp437('Ç'))).toEqual([0x80]);
    expect(Array.from(encodeCp437('ñ'))).toEqual([0xa4]);
    expect(Array.from(encodeCp437('°'))).toEqual([0xf8]);
  });

  it('replaces characters outside CP437 with a question mark', () => {
    expect(Array.from(encodeCp437('a中b\u{1F600}'))).toEqual([0x61, 0x3f, 0x62, 0x3f]);
  });
});
