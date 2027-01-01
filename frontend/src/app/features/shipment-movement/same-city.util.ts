/** "Shivajinagar, Pune" -> "pune": the city is the last part of a booked from/to city. */
const cityOf = (place: string | null | undefined): string => (place ?? '').split(',').pop()!.trim().toLowerCase();

/** Booked for delivery in the city it was booked in. Unknown cities never match. */
export function isSameCity(from: string | null | undefined, to: string | null | undefined): boolean {
  const city = cityOf(from);
  return !!city && city === cityOf(to);
}
