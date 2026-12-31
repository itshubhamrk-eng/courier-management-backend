import { buildXlsx, colName, crc32, uniqueSheetNames } from './xlsx-export.util';

/** Reads back a stored (uncompressed) zip: path -> text, checking each entry's CRC. */
function unzip(bytes: Uint8Array): Record<string, string> {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const dec = new TextDecoder();
  const out: Record<string, string> = {};
  let p = 0;
  while (view.getUint32(p, true) === 0x04034b50) {
    expect(view.getUint16(p + 8, true)).toBe(0);                 // stored
    const crc = view.getUint32(p + 14, true);
    const size = view.getUint32(p + 18, true);
    const nameLen = view.getUint16(p + 26, true);
    const name = dec.decode(bytes.subarray(p + 30, p + 30 + nameLen));
    const data = bytes.subarray(p + 30 + nameLen, p + 30 + nameLen + size);
    expect(crc32(data)).toBe(crc);
    out[name] = dec.decode(data);
    p += 30 + nameLen + size;
  }
  expect(view.getUint32(p, true)).toBe(0x02014b50);            // central directory follows
  return out;
}

describe('xlsx-export.util', () => {
  it('crc32 matches the standard check value', () => {
    expect(crc32(new TextEncoder().encode('123456789'))).toBe(0xcbf43926);
  });

  it('names columns like Excel', () => {
    expect([0, 25, 26, 27, 51, 52, 701, 702].map(colName)).toEqual(['A', 'Z', 'AA', 'AB', 'AZ', 'BA', 'ZZ', 'AAA']);
  });

  it('writes a workbook with every part, one worksheet per sheet', () => {
    const files = unzip(buildXlsx([
      { name: 'Summary', header: ['Stage', 'Pending'], rows: [['Booked', 3], ['Total', 3]], boldRows: [1] },
      { name: 'Shipments', title: ['Pending Shipments', 'All booking dates'], header: ['No.', 'Sender'],
        rows: [['NAGPUR_MAIN-000006', 'रमेश <& "Co">']] }
    ]));

    expect(Object.keys(files)).toEqual(['[Content_Types].xml', '_rels/.rels', 'xl/workbook.xml',
      'xl/_rels/workbook.xml.rels', 'xl/styles.xml', 'xl/worksheets/sheet1.xml', 'xl/worksheets/sheet2.xml']);
    expect(files['xl/workbook.xml']).toContain('<sheet name="Summary" sheetId="1" r:id="rId1"/>');
    expect(files['xl/workbook.xml']).toContain('<sheet name="Shipments" sheetId="2" r:id="rId2"/>');

    const s1 = files['xl/worksheets/sheet1.xml'];
    expect(s1).toContain('<c r="B2"><v>3</v></c>');                         // numbers stay numbers
    expect(s1).toContain('<c r="A3" s="1" t="inlineStr"><is><t xml:space="preserve">Total</t></is></c>'); // bold total
    expect(s1).toContain('ySplit="1"');                                     // header frozen

    const s2 = files['xl/worksheets/sheet2.xml'];
    expect(s2).toContain('<c r="A1" s="1" t="inlineStr"><is><t xml:space="preserve">Pending Shipments</t></is></c>');
    expect(s2).toContain('<row r="4"><c r="A4" s="1"');                     // header under title + blank line
    expect(s2).toContain('ySplit="4"');
    expect(s2).toContain('रमेश &lt;&amp; &quot;Co&quot;&gt;');               // Unicode kept, XML escaped
  });

  it('merges a title row across every column, puts the header right under it, and writes real hyperlinks', () => {
    const files = unzip(buildXlsx([
      { name: 'MIS', title: ['Acme - MIS Report'], mergeTitle: true, header: ['Sr No', 'Awb No', 'View POD'],
        rows: [[1, 'A1', 'View POD'], [2, 'A2', '']],
        links: [{ row: 0, col: 2, url: 'https://app.test/shipments/1?a=1&b=2' }] }
    ]));
    const s = files['xl/worksheets/sheet1.xml'];
    expect(s).toContain('<mergeCells count="1"><mergeCell ref="A1:C1"/></mergeCells>');
    expect(s).toContain('<row r="2"><c r="A2" s="1"');                      // header on row 2, no blank line
    expect(s).toContain('ySplit="2"');
    expect(s).toContain('<c r="C3" s="3" t="inlineStr"><is><t xml:space="preserve">View POD</t></is></c>');
    expect(s).toContain('<hyperlinks><hyperlink ref="C3" r:id="rIdL1"/></hyperlinks>');
    const rels = files['xl/worksheets/_rels/sheet1.xml.rels'];
    expect(rels).toContain('Id="rIdL1"');
    expect(rels).toContain('Target="https://app.test/shipments/1?a=1&amp;b=2" TargetMode="External"');
    expect(files['xl/styles.xml']).toContain('<u/>');
  });

  it('writes no link parts when a sheet has no links', () => {
    const files = unzip(buildXlsx([{ name: 'S', header: ['A'], rows: [[1]] }]));
    expect(Object.keys(files)).not.toContain('xl/worksheets/_rels/sheet1.xml.rels');
    expect(files['xl/worksheets/sheet1.xml']).not.toContain('<hyperlinks>');
  });

  it('makes sheet names valid and unique', () => {
    expect(uniqueSheetNames(['A/B', 'a b', '', 'x'.repeat(40)]))
      .toEqual(['A B', 'a b (2)', 'Sheet3', 'x'.repeat(31)]);
  });
});
