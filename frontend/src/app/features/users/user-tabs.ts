import { UserPlacement } from '@core/models/user.model';

export type UserTabKey = 'company' | 'cp' | 'branch' | 'hub' | 'vendor';

/** The Users screen's tabs, in order; each lists one placement (see the backend's UserPlacement). */
export const USER_TABS: readonly { key: UserTabKey; label: string; placement: UserPlacement }[] = [
  { key: 'company', label: 'Company Users', placement: 'COMPANY' },
  { key: 'cp', label: 'CP Users', placement: 'CP' },
  { key: 'branch', label: 'Branch Users', placement: 'BRANCH' },
  { key: 'hub', label: 'Hub Users', placement: 'HUB' },
  // A vendor's own login, created with the vendor (Vendor Management → Vendors).
  { key: 'vendor', label: 'Vendor Users', placement: 'VENDOR' },
];
