/**
 * File name the browser suggests for "Save as PDF". Prints run in a hidden iframe, and Chrome
 * names the PDF after the main page's title, not the iframe's, so the main page's title is
 * switched to the shipment number for the duration of the print.
 */
export function printFileTitle(numbers: readonly string[]): string {
  const clean = (n: string) => n.replace(/[\\/:*?"<>|]+/g, '-').trim();
  const list = numbers.map(clean).filter((n) => !!n);
  if (!list.length) return 'print';
  return list.length === 1 ? list[0] : `${list[0]} to ${list[list.length - 1]}`;
}

/** Sets the main page's title to `title` and returns a function that puts the old one back
 *  (safe to call more than once: cleanup runs on afterprint and on a fallback timer). */
export function usePrintTitle(title: string): () => void {
  const previous = document.title;
  document.title = title;
  let restored = false;
  return () => {
    if (restored) return;
    restored = true;
    document.title = previous;
  };
}
