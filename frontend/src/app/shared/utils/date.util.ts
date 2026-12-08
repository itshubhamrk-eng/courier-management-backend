/** `yyyy-MM-dd` in the user's own timezone. `toISOString()` gives the UTC day, which in India is
 *  still yesterday until 5:30 AM. */
export function localIsoDate(d = new Date()): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}
