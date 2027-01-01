/**
 * Print rule for the A4 portrait movement documents (Manifest Finalization / Trip Hire Challan,
 * Loading Sheet, DRS, hub Manifest).
 *
 * The page margin is zero and the 10mm white border lives inside the page as body padding.
 * With `@page { margin: 8mm }` a user who picks Margins "None" in the print dialog printed right
 * to the paper edge, and office printers cannot ink the last few mm — the SR column and the
 * "Printed by" line were cut off (reported 2027-01-01). Now Default and None print the same, and
 * a zero page margin also drops the browser's URL/date header and footer.
 */
export const A4_PORTRAIT_SAFE_PRINT_CSS =
  '@page { size: A4 portrait; margin: 0; } body { background: #fff; margin: 0; padding: 10mm; }';
