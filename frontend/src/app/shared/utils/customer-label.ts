/** How a customer reads in pickers and filters: "CODE - Name" (just the name when it has no code). */
export function customerLabel(c: { customerCode?: string | null; displayName: string }): string {
  return c.customerCode ? `${c.customerCode} - ${c.displayName}` : c.displayName;
}
