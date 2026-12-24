import { Manifest } from '@core/models/shipment.model';
import { SelectOption } from '@shared/components/ui-select/ui-select';

export interface PendingManifestFilter {
  /** Only manifests sent from this branch; null keeps every branch. */
  fromBranchId: string | null;
  /** Part of a manifest, shipment or AWB number; blank keeps every manifest. */
  text: string;
  /** Shipment and AWB numbers on each manifest, by manifest id (filled as each card loads them). */
  numbers: Map<string, string[]>;
}

/** The Pending Manifests worklist narrowed by sending branch and by a typed number. */
export function filterPendingManifests(manifests: Manifest[], f: PendingManifestFilter): Manifest[] {
  const q = f.text.trim().toLowerCase();
  return manifests.filter((m) =>
    (!f.fromBranchId || m.bookingBranchId === f.fromBranchId)
    && (!q || m.manifestNumber.toLowerCase().includes(q)
      || (f.numbers.get(m.id) ?? []).some((n) => n.toLowerCase().includes(q))));
}

/** One option per branch that sent a pending manifest, in first-seen order. */
export function fromBranchOptions(manifests: Manifest[], names: Map<string, string>): SelectOption[] {
  const seen = new Set<string>();
  return manifests
    .filter((m) => !seen.has(m.bookingBranchId) && !!seen.add(m.bookingBranchId))
    .map((m) => ({ value: m.bookingBranchId, label: names.get(m.bookingBranchId) ?? m.bookingBranchId }));
}
