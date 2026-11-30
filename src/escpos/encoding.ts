const CP437_UPPER_HALF =
  'ÇüéâäàåçêëèïîìÄÅÉæÆôöòûùÿÖÜ¢£¥₧ƒáíóúñÑªº¿⌐¬½¼¡«»░▒▓│┤╡╢╖╕╣║╗╝╜╛┐└┴┬├─┼╞╟╚╔╩╦╠═╬╧╨╤╥╙╘╒╓╫╪┘┌█▄▌▐▀αßΓπΣσµτΦΘΩδ∞φε∩≡±≥≤⌠⌡÷≈°∙·√ⁿ²■ ';

const UNKNOWN_CHARACTER = 0x3f;

const CP437_BYTES: ReadonlyMap<string, number> = new Map(
  [...CP437_UPPER_HALF].map((character, index) => [character, 0x80 + index]),
);

export type TextSubstitution = readonly [pattern: RegExp | string, replacement: string];

export const DEFAULT_SUBSTITUTIONS: readonly TextSubstitution[] = [
  [/[‘’‚′]/g, "'"],
  [/[“”„″]/g, '"'],
  [/[‐-―−]/g, '-'],
  [/[•●]/g, '*'],
  [/…/g, '...'],
  [/[   ]/g, ' '],
  [/×/g, 'x'],
  [/[\r\t]/g, ' '],
];

const applySubstitution = (text: string, [pattern, replacement]: TextSubstitution): string =>
  typeof pattern === 'string' ? text.split(pattern).join(replacement) : text.replace(pattern, replacement);

export const toPrintableText = (text: string, substitutions: readonly TextSubstitution[] = []): string =>
  [...substitutions, ...DEFAULT_SUBSTITUTIONS].reduce(applySubstitution, text);

const toByte = (character: string): number => {
  const code = character.charCodeAt(0);
  if (character.length === 1 && code < 0x80) return code;
  return CP437_BYTES.get(character) ?? UNKNOWN_CHARACTER;
};

export const encodeCp437 = (text: string, substitutions: readonly TextSubstitution[] = []): Uint8Array =>
  Uint8Array.from([...toPrintableText(text, substitutions)], toByte);
