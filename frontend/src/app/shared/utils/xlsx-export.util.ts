/**
 * Minimal Excel (.xlsx) writer — no third-party library. An .xlsx file is a zip of a few XML
 * parts; this builds them (inline strings, no shared-string table) and zips them uncompressed
 * ("stored"), which every Excel, LibreOffice and Google Sheets version opens.
 *
 * What it supports, and all the reports here need: several sheets, a bold frozen header row,
 * numbers kept as numbers (so Excel can sum them), optional bold total rows, column widths
 * sized to the content, and any Unicode text (Marathi names included). A sheet may also merge
 * its title lines across the table and carry real (clickable) hyperlink cells.
 */

export type XlsxCell = string | number | null | undefined;

export interface XlsxSheet {
  /** Tab name. Cut to 31 characters and stripped of the characters Excel forbids. */
  name: string;
  /** Optional lines above the table (title, filters). Rendered bold, one per row. */
  title?: string[];
  header: string[];
  rows: XlsxCell[][];
  /** Indices (0-based) into `rows` to render bold, e.g. a Total row. */
  boldRows?: number[];
  /** Merge each title line across every header column (centered), with the header right under
   *  the title — no blank line between. */
  mergeTitle?: boolean;
  /** Cells of `rows` that open a web address when clicked; the cell keeps its own text. */
  links?: XlsxLink[];
}

/** A hyperlink on one cell: `row`/`col` index into `rows` (0-based). */
export interface XlsxLink {
  row: number;
  col: number;
  url: string;
}

/** Builds the workbook and triggers a browser download. */
export function downloadXlsx(filename: string, sheets: XlsxSheet[]): void {
  const blob = new Blob([buildXlsx(sheets)], {
    type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
  });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename.endsWith('.xlsx') ? filename : `${filename}.xlsx`;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 0);
}

/** The .xlsx file bytes. Exported for tests. */
export function buildXlsx(sheets: XlsxSheet[]): Uint8Array {
  if (!sheets.length) { sheets = [{ name: 'Sheet1', header: [], rows: [] }]; }
  const names = uniqueSheetNames(sheets.map((s) => s.name));
  const files: { path: string; data: string }[] = [
    { path: '[Content_Types].xml', data: contentTypes(sheets.length) },
    { path: '_rels/.rels', data: ROOT_RELS },
    { path: 'xl/workbook.xml', data: workbook(names) },
    { path: 'xl/_rels/workbook.xml.rels', data: workbookRels(sheets.length) },
    { path: 'xl/styles.xml', data: STYLES },
    ...sheets.map((s, i) => ({ path: `xl/worksheets/sheet${i + 1}.xml`, data: worksheet(s) })),
    ...sheets.flatMap((s, i) => s.links?.length
      ? [{ path: `xl/worksheets/_rels/sheet${i + 1}.xml.rels`, data: sheetRels(s.links) }] : [])
  ];
  const enc = new TextEncoder();
  return zipStore(files.map((f) => ({ path: f.path, data: enc.encode(f.data) })));
}

// --------------------------------------------------------------------- XML parts

const XML = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n';
const NS_MAIN = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main';
const NS_REL = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships';
const NS_PKG_REL = 'http://schemas.openxmlformats.org/package/2006/relationships';

const ROOT_RELS = `${XML}<Relationships xmlns="${NS_PKG_REL}">`
  + `<Relationship Id="rId1" Type="${NS_REL}/officeDocument" Target="xl/workbook.xml"/></Relationships>`;

/** Style 0 = normal, 1 = bold (header, titles, totals), 2 = bold centered (merged title),
 *  3 = hyperlink (blue, underlined). */
const STYLES = `${XML}<styleSheet xmlns="${NS_MAIN}">`
  + '<fonts count="3"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font>'
  + '<font><u/><sz val="11"/><color rgb="FF0563C1"/><name val="Calibri"/></font></fonts>'
  + '<fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>'
  + '<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>'
  + '<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>'
  + '<cellXfs count="4"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>'
  + '<xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>'
  + '<xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1" applyAlignment="1"><alignment horizontal="center"/></xf>'
  + '<xf numFmtId="0" fontId="2" fillId="0" borderId="0" xfId="0" applyFont="1"/></cellXfs>'
  + '<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>';

function contentTypes(n: number): string {
  const sheets = Array.from({ length: n }, (_, i) =>
    `<Override PartName="/xl/worksheets/sheet${i + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>`).join('');
  return `${XML}<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">`
    + '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
    + '<Default Extension="xml" ContentType="application/xml"/>'
    + '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>'
    + '<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>'
    + `${sheets}</Types>`;
}

function workbook(names: string[]): string {
  const sheets = names.map((n, i) => `<sheet name="${esc(n)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>`).join('');
  return `${XML}<workbook xmlns="${NS_MAIN}" xmlns:r="${NS_REL}"><sheets>${sheets}</sheets></workbook>`;
}

function workbookRels(n: number): string {
  const rels = Array.from({ length: n }, (_, i) =>
    `<Relationship Id="rId${i + 1}" Type="${NS_REL}/worksheet" Target="worksheets/sheet${i + 1}.xml"/>`).join('');
  return `${XML}<Relationships xmlns="${NS_PKG_REL}">${rels}`
    + `<Relationship Id="rId${n + 1}" Type="${NS_REL}/styles" Target="styles.xml"/></Relationships>`;
}

function sheetRels(links: XlsxLink[]): string {
  const rels = links.map((l, i) =>
    `<Relationship Id="rIdL${i + 1}" Type="${NS_REL}/hyperlink" Target="${esc(l.url)}" TargetMode="External"/>`).join('');
  return `${XML}<Relationships xmlns="${NS_PKG_REL}">${rels}</Relationships>`;
}

function worksheet(s: XlsxSheet): string {
  const title = s.title ?? [];
  const merged = !!s.mergeTitle && title.length > 0;
  const spacer = title.length && !merged ? 1 : 0;
  const lines: { cells: XlsxCell[]; style: number }[] = [
    ...title.map((t) => ({ cells: [t] as XlsxCell[], style: merged ? 2 : 1 })),
    ...(spacer ? [{ cells: [] as XlsxCell[], style: 0 }] : []),
    { cells: s.header, style: 1 },
    ...s.rows.map((r, i) => ({ cells: r, style: (s.boldRows ?? []).includes(i) ? 1 : 0 }))
  ];
  const headerRow = title.length + spacer + 1;   // 1-based row of the header
  const firstDataRow = headerRow + 1;
  const linkAt = new Map((s.links ?? []).map((l) => [`${l.row}:${l.col}`, l]));

  const colCount = Math.max(s.header.length, ...s.rows.map((r) => r.length), 1);
  const widths = Array.from({ length: colCount }, (_, c) => {
    const longest = Math.max(String(s.header[c] ?? '').length,
      ...s.rows.map((r) => String(r[c] ?? '').length));
    return Math.min(60, Math.max(8, longest + 2));
  });
  const cols = '<cols>' + widths.map((w, i) => `<col min="${i + 1}" max="${i + 1}" width="${w}" customWidth="1"/>`).join('') + '</cols>';

  const rowsXml = lines.map((line, r) => {
    const dataIndex = r + 1 - firstDataRow;
    const cells = line.cells.map((v, c) =>
      cell(`${colName(c)}${r + 1}`, v, dataIndex >= 0 && linkAt.has(`${dataIndex}:${c}`) ? 3 : line.style)).join('');
    return `<row r="${r + 1}">${cells}</row>`;
  }).join('');
  const merges = merged
    ? `<mergeCells count="${title.length}">`
      + title.map((_, i) => `<mergeCell ref="A${i + 1}:${colName(colCount - 1)}${i + 1}"/>`).join('') + '</mergeCells>'
    : '';
  const hyperlinks = s.links?.length
    ? '<hyperlinks>' + s.links.map((l, i) =>
      `<hyperlink ref="${colName(l.col)}${l.row + firstDataRow}" r:id="rIdL${i + 1}"/>`).join('') + '</hyperlinks>'
    : '';

  // Freeze everything above the first data row, so the header stays visible on scroll.
  const pane = `<sheetViews><sheetView workbookViewId="0"><pane ySplit="${headerRow}" topLeftCell="A${headerRow + 1}" `
    + 'activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>';
  return `${XML}<worksheet xmlns="${NS_MAIN}" xmlns:r="${NS_REL}">${pane}${cols}<sheetData>${rowsXml}</sheetData>`
    + `${merges}${hyperlinks}</worksheet>`;
}

function cell(ref: string, v: XlsxCell, style: number): string {
  const s = style ? ` s="${style}"` : '';
  if (v === null || v === undefined || v === '') { return style ? `<c r="${ref}"${s}/>` : ''; }
  if (typeof v === 'number' && Number.isFinite(v)) { return `<c r="${ref}"${s}><v>${v}</v></c>`; }
  return `<c r="${ref}"${s} t="inlineStr"><is><t xml:space="preserve">${esc(String(v))}</t></is></c>`;
}

/** 0 -> A, 25 -> Z, 26 -> AA. */
export function colName(i: number): string {
  let s = '';
  for (let n = i + 1; n > 0; n = Math.floor((n - 1) / 26)) { s = String.fromCharCode(65 + ((n - 1) % 26)) + s; }
  return s;
}

/** XML-escapes text and drops control characters XML 1.0 cannot carry. */
function esc(s: string): string {
  return s.replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F]/g, '')
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}

/** Excel tab names: at most 31 characters, none of []:*?/\ , unique (case-insensitive). */
export function uniqueSheetNames(names: string[]): string[] {
  const seen = new Set<string>();
  return names.map((raw, i) => {
    const base = (raw || `Sheet${i + 1}`).replace(/[[\]:*?/\\]/g, ' ').trim().slice(0, 31) || `Sheet${i + 1}`;
    let name = base;
    for (let n = 2; seen.has(name.toLowerCase()); n++) {
      const suffix = ` (${n})`;
      name = base.slice(0, 31 - suffix.length) + suffix;
    }
    seen.add(name.toLowerCase());
    return name;
  });
}

// --------------------------------------------------------------------- zip (stored)

const CRC_TABLE = (() => {
  const t = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) { c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; }
    t[n] = c >>> 0;
  }
  return t;
})();

export function crc32(data: Uint8Array): number {
  let c = 0xffffffff;
  for (let i = 0; i < data.length; i++) { c = CRC_TABLE[(c ^ data[i]) & 0xff] ^ (c >>> 8); }
  return (c ^ 0xffffffff) >>> 0;
}

/** A zip archive with every entry stored (no compression). */
function zipStore(entries: { path: string; data: Uint8Array }[]): Uint8Array {
  const enc = new TextEncoder();
  const chunks: Uint8Array[] = [];
  const central: Uint8Array[] = [];
  let offset = 0;
  // Fixed DOS timestamp (1 Jan 2020): content, not the clock, decides the file.
  const time = 0, date = ((2020 - 1980) << 9) | (1 << 5) | 1;

  for (const e of entries) {
    const name = enc.encode(e.path);
    const crc = crc32(e.data);
    const local = new DataView(new ArrayBuffer(30));
    local.setUint32(0, 0x04034b50, true);
    local.setUint16(4, 20, true);              // version needed
    local.setUint16(6, 0x0800, true);          // UTF-8 names
    local.setUint16(8, 0, true);               // method: stored
    local.setUint16(10, time, true);
    local.setUint16(12, date, true);
    local.setUint32(14, crc, true);
    local.setUint32(18, e.data.length, true);
    local.setUint32(22, e.data.length, true);
    local.setUint16(26, name.length, true);
    local.setUint16(28, 0, true);
    chunks.push(new Uint8Array(local.buffer), name, e.data);

    const dir = new DataView(new ArrayBuffer(46));
    dir.setUint32(0, 0x02014b50, true);
    dir.setUint16(4, 20, true);                // version made by
    dir.setUint16(6, 20, true);                // version needed
    dir.setUint16(8, 0x0800, true);
    dir.setUint16(10, 0, true);
    dir.setUint16(12, time, true);
    dir.setUint16(14, date, true);
    dir.setUint32(16, crc, true);
    dir.setUint32(20, e.data.length, true);
    dir.setUint32(24, e.data.length, true);
    dir.setUint16(28, name.length, true);
    dir.setUint32(42, offset, true);           // local header offset (other fields 0)
    central.push(new Uint8Array(dir.buffer), name);

    offset += 30 + name.length + e.data.length;
  }

  const dirSize = central.reduce((n, c) => n + c.length, 0);
  const end = new DataView(new ArrayBuffer(22));
  end.setUint32(0, 0x06054b50, true);
  end.setUint16(8, entries.length, true);
  end.setUint16(10, entries.length, true);
  end.setUint32(12, dirSize, true);
  end.setUint32(16, offset, true);

  const parts = [...chunks, ...central, new Uint8Array(end.buffer)];
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let pos = 0;
  for (const p of parts) { out.set(p, pos); pos += p.length; }
  return out;
}
