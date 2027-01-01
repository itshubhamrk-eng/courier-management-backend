import { packageId, parsePackageId } from '../shipment/shipment-label-print.util';

/** What a manifest In Scan needs of each shipment to count its packages. */
export interface PackageScanShipment {
  trackingNumber: string;
  shipmentNumber: string;
  numberOfPackages?: number | null;
}

export type PackageScanOutcome = 'added' | 'duplicate' | 'not-on-manifest' | 'out-of-range' | 'scan-package-label';

/** Scanned package numbers per tracking number. */
export type ScannedPackages = ReadonlyMap<string, ReadonlySet<number>>;

export function packageCount(s: PackageScanShipment): number {
  return s.numberOfPackages && s.numberOfPackages > 0 ? s.numberOfPackages : 1;
}

/**
 * One scan in the package-by-package In Scan. A label carries `<shipment no.>-NNN`
 * (`<AWB>-NNN` when printed before 2027); a plain AWB or
 * shipment number (consignment-note barcode/QR) stands for package 1 of a one-package
 * shipment only. Returns the outcome and the updated tally (the input is never changed).
 */
export function recordPackageScan(shipments: readonly PackageScanShipment[], scanned: ScannedPackages,
                                  raw: string): { outcome: PackageScanOutcome; trackingNumber?: string;
                                                  packageNo?: number; scanned: Map<string, Set<number>> } {
  const next = new Map([...scanned].map(([k, v]) => [k, new Set(v)]));
  const value = raw.trim().toLowerCase();
  const pkg = parsePackageId(value);
  const byPackage = pkg ? shipments.find((s) => s.trackingNumber.toLowerCase() === pkg.number) : undefined;
  const plain = shipments.find((s) =>
    s.trackingNumber.toLowerCase() === value || s.shipmentNumber.toLowerCase() === value);
  // A whole shipment no. that ends in -NNN is not a label, so this counts only when nothing matches plainly.
  const byLabel = byPackage ?? (pkg && !plain ? shipments.find((s) => s.shipmentNumber.toLowerCase() === pkg.number) : undefined);

  let shipment: PackageScanShipment | undefined;
  let packageNo: number;
  if (byLabel && pkg) {
    shipment = byLabel;
    packageNo = pkg.packageNo;
  } else if (plain) {
    if (packageCount(plain) > 1) return { outcome: 'scan-package-label', trackingNumber: plain.trackingNumber, scanned: next };
    shipment = plain;
    packageNo = 1;
  } else {
    return { outcome: 'not-on-manifest', scanned: next };
  }

  if (packageNo < 1 || packageNo > packageCount(shipment)) {
    return { outcome: 'out-of-range', trackingNumber: shipment.trackingNumber, packageNo, scanned: next };
  }
  const set = next.get(shipment.trackingNumber) ?? new Set<number>();
  if (set.has(packageNo)) return { outcome: 'duplicate', trackingNumber: shipment.trackingNumber, packageNo, scanned: next };
  set.add(packageNo);
  next.set(shipment.trackingNumber, set);
  return { outcome: 'added', trackingNumber: shipment.trackingNumber, packageNo, scanned: next };
}

/** Every scanned label, as `<AWB>-NNN`, to send with the In Scan. */
export function scannedLabels(scanned: ScannedPackages): string[] {
  const out: string[] = [];
  for (const [awb, nums] of scanned) for (const n of [...nums].sort((a, b) => a - b)) out.push(packageId(awb, n));
  return out;
}

/** Shipments with every package scanned, and those still short. */
export function receivedSplit(shipments: readonly PackageScanShipment[],
                              scanned: ScannedPackages): { complete: string[]; short: string[] } {
  const complete: string[] = [];
  const short: string[] = [];
  for (const s of shipments) {
    const n = scanned.get(s.trackingNumber)?.size ?? 0;
    (n === packageCount(s) ? complete : short).push(s.trackingNumber);
  }
  return { complete, short };
}

/**
 * Click instead of scanning: `received` marks every package of the shipment as scanned (the
 * same `<AWB>-NNN` labels a scan would send); otherwise clears it. The input is never changed.
 */
export function markShipmentReceived(scanned: ScannedPackages, shipment: PackageScanShipment,
                                     received: boolean): Map<string, Set<number>> {
  const next = new Map([...scanned].map(([k, v]) => [k, new Set(v)]));
  if (received) {
    next.set(shipment.trackingNumber, new Set(Array.from({ length: packageCount(shipment) }, (_, i) => i + 1)));
  } else {
    next.delete(shipment.trackingNumber);
  }
  return next;
}
