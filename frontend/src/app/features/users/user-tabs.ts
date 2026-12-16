/** Tabs of the Users page; each lists users placed at one kind of branch (server `placement`). */
export type UserTab = 'company' | 'cp' | 'branch' | 'hub' | 'vendor';

export const USER_TABS: readonly { id: UserTab; label: string }[] = [
  { id: 'company', label: 'Company Users' },
  { id: 'cp', label: 'CP Users' },
  { id: 'branch', label: 'Branch Users' },
  { id: 'hub', label: 'Hub Users' },
  { id: 'vendor', label: 'Vendor Users' }
];

/** The server's `placement` filter value for a tab. */
export function placementOf(tab: UserTab): string {
  return tab.toUpperCase();
}
