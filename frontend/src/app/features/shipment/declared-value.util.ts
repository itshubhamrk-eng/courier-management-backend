/**
 * Declared Value after the item rows change. When any item carries a Value, the shipment's
 * Declared Value is their sum (as before). When none does, the figure typed into the
 * Declared Value box itself is kept, so the box can be filled directly without per-item Values.
 */
export function declaredValueFromItems(items: readonly { declaredValue?: number | null }[],
                                       current: number | null | undefined): number | null {
  const total = items.reduce((sum, i) => sum + (i.declaredValue ?? 0), 0);
  if (total > 0) return total;
  return current != null && current > 0 ? current : null;
}
