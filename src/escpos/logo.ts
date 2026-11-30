import type { ReceiptLayout } from './types';

const LOGO_WIDTH_RATIO = 0.4;
const LOGO_MAX_HEIGHT_DOTS = 120;
const DOTS_PER_BYTE = 8;

export interface LogoBox {
  width: number;
  height: number;
}

export const logoBoxFor = (layout: ReceiptLayout): LogoBox => ({
  width: Math.max(
    DOTS_PER_BYTE,
    Math.floor((layout.dotsPerLine * LOGO_WIDTH_RATIO) / DOTS_PER_BYTE) * DOTS_PER_BYTE,
  ),
  height: LOGO_MAX_HEIGHT_DOTS,
});
