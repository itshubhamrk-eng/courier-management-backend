import { vi } from 'vitest';

/** Reads back a stored (uncompressed) zip: path -> text. */
export function unzipText(bytes: Uint8Array): Record<string, string> {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const dec = new TextDecoder();
  const out: Record<string, string> = {};
  let p = 0;
  while (p + 4 <= bytes.length && view.getUint32(p, true) === 0x04034b50) {
    const size = view.getUint32(p + 18, true);
    const nameLen = view.getUint16(p + 26, true);
    const name = dec.decode(bytes.subarray(p + 30, p + 30 + nameLen));
    out[name] = dec.decode(bytes.subarray(p + 30 + nameLen, p + 30 + nameLen + size));
    p += 30 + nameLen + size;
  }
  return out;
}

export interface CapturedDownload {
  /** The `download` file name of the last clicked link. */
  filename(): string;
  /** MIME type of the last blob handed to `URL.createObjectURL`. */
  type(): string;
  /** First worksheet XML of the last .xlsx download (empty if none). */
  sheet(): Promise<string>;
  /** Plain-text cell values of the first worksheet, row by row. */
  rows(): Promise<string[][]>;
}

/**
 * Spies on the browser download path (`createObjectURL` + anchor click) so a spec can
 * check what a report's Export button wrote. Call before triggering the export.
 */
export function captureDownload(): CapturedDownload {
  let blob: Blob | undefined;
  let name = '';
  vi.spyOn(URL, 'createObjectURL').mockImplementation((b: Blob | MediaSource) => { blob = b as Blob; return 'blob:x'; });
  vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => undefined);
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { name = this.download; });
  const sheet = async () => {
    if (!blob) { return ''; }
    const files = unzipText(new Uint8Array(await blob.arrayBuffer()));
    return files['xl/worksheets/sheet1.xml'] ?? '';
  };
  return {
    filename: () => name,
    type: () => blob?.type ?? '',
    sheet,
    rows: async () => {
      const xml = await sheet();
      const colIndex = (ref: string) => ref.split('').reduce((n, ch) => n * 26 + ch.charCodeAt(0) - 64, 0) - 1;
      const unesc = (t: string) => t.replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&amp;/g, '&');
      // Empty cells are not written, so place each value by its column letter; gaps become ''.
      return Array.from(xml.matchAll(/<row r="\d+">(.*?)<\/row>/g)).map((m) => {
        const line: string[] = [];
        for (const c of m[1].matchAll(/<c r="([A-Z]+)\d+"[^>]*?(?:\/>|>(?:<v>(.*?)<\/v>|<is><t[^>]*>(.*?)<\/t><\/is>)<\/c>)/g)) {
          const at = colIndex(c[1]);
          while (line.length < at) { line.push(''); }
          line[at] = unesc(c[2] ?? c[3] ?? '');
        }
        return line;
      });
    }
  };
}

export const XLSX_TYPE = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
