import type { PaperWidth, PrinterProfile, PrinterSettings, PrinterTransport, ReceiptLayout } from './types';

const ALL_TRANSPORTS: readonly PrinterTransport[] = ['bluetooth-classic', 'ble', 'network', 'usb'];
const BLUETOOTH_DUAL: readonly PrinterTransport[] = ['bluetooth-classic', 'ble'];
const BLUETOOTH_CLASSIC: readonly PrinterTransport[] = ['bluetooth-classic'];
const NETWORK_ONLY: readonly PrinterTransport[] = ['network', 'usb'];
const NETWORK_AND_CLASSIC: readonly PrinterTransport[] = ['network', 'bluetooth-classic', 'usb'];

const STAR_EMULATION_NOTE = 'Enable ESC/POS emulation in the Star Quick Setup Utility before printing.';

export const PAPER_DEFAULTS: Record<PaperWidth, Pick<ReceiptLayout, 'charsPerLine' | 'dotsPerLine'>> = {
  58: { charsPerLine: 32, dotsPerLine: 384 },
  80: { charsPerLine: 48, dotsPerLine: 576 },
};

const profile = (
  brand: string,
  model: string,
  paperWidth: PaperWidth,
  transports: readonly PrinterTransport[],
  nameHints: readonly string[],
  overrides: Partial<Pick<PrinterProfile, 'dotsPerLine' | 'charsPerLine' | 'setupNote'>> = {},
): PrinterProfile => ({
  id: `${brand}-${model}`.toLowerCase().replace(/[^a-z0-9]+/g, '-'),
  brand,
  model,
  paperWidth,
  transports,
  nameHints,
  ...PAPER_DEFAULTS[paperWidth],
  ...overrides,
});

export const DEFAULT_PROFILE = profile('Generic', 'Generic 58mm', 58, ALL_TRANSPORTS, []);

export const PRINTER_PROFILES: readonly PrinterProfile[] = [
  DEFAULT_PROFILE,
  profile('Generic', 'Generic 80mm', 80, ALL_TRANSPORTS, []),
  profile('Epson', 'TM-T20III', 80, NETWORK_ONLY, ['TM-T20']),
  profile('Epson', 'TM-T82III', 80, NETWORK_ONLY, ['TM-T82']),
  profile('Epson', 'TM-T88VI', 80, NETWORK_ONLY, ['TM-T88'], { dotsPerLine: 512, charsPerLine: 42 }),
  profile('Epson', 'TM-m30II', 80, NETWORK_AND_CLASSIC, ['TM-m30']),
  profile('Epson', 'TM-P20II', 58, BLUETOOTH_CLASSIC, ['TM-P20']),
  profile('Epson', 'TM-P80II', 80, BLUETOOTH_CLASSIC, ['TM-P80']),
  profile('Star', 'mC-Print3', 80, NETWORK_AND_CLASSIC, ['mC-Print3', 'MCP31'], {
    setupNote: STAR_EMULATION_NOTE,
  }),
  profile('Star', 'SM-L200', 58, BLUETOOTH_DUAL, ['SM-L200'], { setupNote: STAR_EMULATION_NOTE }),
  profile('Xprinter', 'XP-58IIH', 58, BLUETOOTH_DUAL, ['XP-58']),
  profile('Xprinter', 'XP-P323B', 58, BLUETOOTH_DUAL, ['XP-P323']),
  profile('Xprinter', 'XP-80C', 80, NETWORK_AND_CLASSIC, ['XP-80']),
  profile('Xprinter', 'XP-N160II', 80, NETWORK_AND_CLASSIC, ['XP-N160']),
  profile('Rongta', 'RPP02N', 58, BLUETOOTH_DUAL, ['RPP02']),
  profile('Rongta', 'RPP300', 80, BLUETOOTH_DUAL, ['RPP300']),
  profile('Rongta', 'RP326', 80, NETWORK_AND_CLASSIC, ['RP326']),
  profile('HPRT', 'MPT-II', 58, BLUETOOTH_CLASSIC, ['MPT-II']),
  profile('HPRT', 'TP805', 80, NETWORK_ONLY, ['TP805']),
  profile('Bixolon', 'SPP-R200III', 58, BLUETOOTH_CLASSIC, ['SPP-R200']),
  profile('Bixolon', 'SRP-350plusIII', 80, NETWORK_ONLY, ['SRP-350'], { dotsPerLine: 512, charsPerLine: 42 }),
  profile('Citizen', 'CMP-20II', 58, BLUETOOTH_CLASSIC, ['CMP-20']),
  profile('Citizen', 'CT-S310II', 80, NETWORK_AND_CLASSIC, ['CT-S310']),
  profile('MUNBYN', 'IMP001', 58, BLUETOOTH_DUAL, ['IMP001']),
  profile('MUNBYN', 'ITPP047', 80, NETWORK_AND_CLASSIC, ['ITPP047']),
  profile('GOOJPRT', 'PT-210', 58, BLUETOOTH_DUAL, ['PT-210']),
  profile('GOOJPRT', 'MTP-II', 58, BLUETOOTH_DUAL, ['MTP-II']),
];

export const PRINTER_BRANDS: readonly string[] = [...new Set(PRINTER_PROFILES.map(item => item.brand))];

export const getProfile = (profileId: string): PrinterProfile =>
  PRINTER_PROFILES.find(item => item.id === profileId) ?? DEFAULT_PROFILE;

export const getProfilesForBrand = (brand: string): PrinterProfile[] =>
  PRINTER_PROFILES.filter(item => item.brand === brand);

const normalizeName = (value: string) => value.toUpperCase().replace(/[\s_]/g, '-');

export const suggestProfile = (deviceName: string): PrinterProfile => {
  const name = normalizeName(deviceName);
  return (
    PRINTER_PROFILES.find(item => item.nameHints.some(hint => name.includes(normalizeName(hint)))) ??
    DEFAULT_PROFILE
  );
};

export const layoutFor = (printer: PrinterSettings): ReceiptLayout => {
  const selected = getProfile(printer.profileId);
  const metrics = selected.paperWidth === printer.paperWidth ? selected : PAPER_DEFAULTS[printer.paperWidth];
  return {
    charsPerLine: metrics.charsPerLine,
    dotsPerLine: metrics.dotsPerLine,
  };
};
