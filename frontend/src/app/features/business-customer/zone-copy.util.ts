import { PricingZone, ZoneLocation } from '@core/models/pricing-zone.model';
import { SelectOption } from '@shared/components/ui-select/ui-select';

/** A location chosen in the create flow, before the zone exists to post it to. */
export interface PendingLocation { districtId: string; cityId: string | null; label: string; }

/** Zones whose districts/cities can be copied into zone {@code currentId}: every other zone with
 *  locations (catch-all zones have none), any customer, labelled "Customer — Zone (count)". */
export function zoneCopyOptions(zones: PricingZone[], currentId: string | null): SelectOption[] {
  return zones
    .filter((z) => z.id !== currentId && !z.fallbackScope && z.locations.length > 0)
    .map((z) => ({ value: z.id, label: `${z.customerName ?? 'Customer'} — ${z.zoneName} (${z.locations.length})` }))
    .sort((a, b) => a.label.localeCompare(b.label));
}

export function locationLabel(l: ZoneLocation): string {
  return l.cityName ? `${l.cityName}, ${l.districtName}` : (l.districtName ?? l.districtId);
}

/** Create flow: puts {@code copied} above {@code pending}, skipping any the list already covers
 *  (same city, or a whole district against anything in it). */
export function addCopiedLocations(pending: PendingLocation[], copied: ZoneLocation[]):
  { list: PendingLocation[]; added: number; skipped: number } {
  const fresh: PendingLocation[] = [];
  let skipped = 0;
  for (const l of copied) {
    const cityId = l.cityId ?? null;
    const clash = [...fresh, ...pending].some((p) => p.districtId === l.districtId && (p.cityId === null || cityId === null || p.cityId === cityId));
    if (clash) { skipped++; continue; }
    fresh.push({ districtId: l.districtId, cityId, label: locationLabel(l) });
  }
  return { list: [...fresh, ...pending], added: fresh.length, skipped };
}

/** Ids to show first after an add: the locations in {@code after} that {@code before} did not have,
 *  then the ones added earlier. */
export function recentLocationIds(before: ZoneLocation[], after: ZoneLocation[], recent: string[]): string[] {
  const known = new Set(before.map((l) => l.id));
  return [...after.filter((l) => !known.has(l.id)).map((l) => l.id), ...recent];
}

/** {@code recent} locations first, newest on top; the rest keep the server's order (by district). */
export function recentFirst(locations: ZoneLocation[], recent: string[]): ZoneLocation[] {
  const byId = new Map(locations.map((l) => [l.id, l]));
  const top = recent.map((id) => byId.get(id)).filter((l): l is ZoneLocation => !!l);
  const onTop = new Set(top.map((l) => l.id));
  return [...top, ...locations.filter((l) => !onTop.has(l.id))];
}
