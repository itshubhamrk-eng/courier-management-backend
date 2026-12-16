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

/** Create flow: appends {@code copied} to {@code pending}, skipping any the list already covers
 *  (same city, or a whole district against anything in it). */
export function addCopiedLocations(pending: PendingLocation[], copied: ZoneLocation[]):
  { list: PendingLocation[]; added: number; skipped: number } {
  const list = [...pending];
  let added = 0;
  let skipped = 0;
  for (const l of copied) {
    const cityId = l.cityId ?? null;
    const clash = list.some((p) => p.districtId === l.districtId && (p.cityId === null || cityId === null || p.cityId === cityId));
    if (clash) { skipped++; continue; }
    list.push({ districtId: l.districtId, cityId, label: locationLabel(l) });
    added++;
  }
  return { list, added, skipped };
}
