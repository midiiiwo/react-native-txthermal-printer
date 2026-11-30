import { logoBoxFor } from '../logo';
import { DEFAULT_PROFILE, PRINTER_PROFILES, getProfile, layoutFor, suggestProfile } from '../profiles';

describe('printer profiles', () => {
  it('has unique ids', () => {
    const ids = PRINTER_PROFILES.map(profile => profile.id);
    expect(new Set(ids).size).toBe(ids.length);
  });

  it('defaults to the generic 58mm profile', () => {
    expect(DEFAULT_PROFILE).toMatchObject({ paperWidth: 58, charsPerLine: 32, dotsPerLine: 384 });
    expect(getProfile('missing')).toBe(DEFAULT_PROFILE);
  });

  it('suggests a profile from the Bluetooth name', () => {
    expect(suggestProfile('XP-58IIH').model).toBe('XP-58IIH');
    expect(suggestProfile('rpp02n_1234').model).toBe('RPP02N');
    expect(suggestProfile('PT 210 printer').model).toBe('PT-210');
    expect(suggestProfile('Some Printer')).toBe(DEFAULT_PROFILE);
  });

  it('uses profile metrics when the paper width matches', () => {
    const epson = PRINTER_PROFILES.find(profile => profile.model === 'TM-T88VI')!;
    expect(layoutFor({ profileId: epson.id, paperWidth: 80 })).toEqual({
      charsPerLine: 42,
      dotsPerLine: 512,
    });
  });

  it('falls back to paper defaults when the width is overridden', () => {
    expect(layoutFor({ profileId: DEFAULT_PROFILE.id, paperWidth: 80 })).toEqual({
      charsPerLine: 48,
      dotsPerLine: 576,
    });
  });
});

describe('logoBoxFor', () => {
  it('limits the logo to 40% of the printable width in whole bytes', () => {
    expect(logoBoxFor({ charsPerLine: 32, dotsPerLine: 384 }).width).toBe(152);
    expect(logoBoxFor({ charsPerLine: 48, dotsPerLine: 576 }).width).toBe(224);
    expect(logoBoxFor({ charsPerLine: 42, dotsPerLine: 512 }).width).toBe(200);
  });

  it('caps the logo height at 15mm on a 203 dpi head', () => {
    expect(logoBoxFor({ charsPerLine: 32, dotsPerLine: 384 }).height).toBe(120);
    expect(logoBoxFor({ charsPerLine: 48, dotsPerLine: 576 }).height).toBe(120);
  });
});
