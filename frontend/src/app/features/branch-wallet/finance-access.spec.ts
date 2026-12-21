import { describe, expect, it } from 'vitest';
import { TickAction } from '@core/auth/ticks.service';
import { financeAccess } from './finance-access';

type Held = Record<string, TickAction[]>;
const can = (held: Held) => (menu: string, action: TickAction) => (held[menu] ?? []).includes(action);

describe('financeAccess', () => {
  it('shows the branch picker to whoever reaches every branch, whatever the role', () => {
    expect(financeAccess(can({}), true, false).pickBranch).toBe(true);
    expect(financeAccess(can({}), false, true).pickBranch).toBe(false);
  });

  it('falls back to the admin rule while the reach is unknown', () => {
    expect(financeAccess(can({}), null, true).pickBranch).toBe(true);
    expect(financeAccess(can({}), null, false).pickBranch).toBe(false);
  });

  it('credit and debit follow Update on Branch Wallet; recharge follows Create', () => {
    const a = financeAccess(can({ 'branch-wallet': ['READ', 'CREATE'] }), false, false);
    expect(a.recharge).toBe(true);
    expect(a.credit).toBe(false);
    expect(a.debit).toBe(false);

    const b = financeAccess(can({ 'branch-wallet': ['UPDATE'] }), false, false);
    expect(b.credit).toBe(true);
    expect(b.debit).toBe(true);
    expect(b.recharge).toBe(false);
  });

  it('request top-up follows Create on Top-up Requests, not on Branch Wallet', () => {
    expect(financeAccess(can({ 'branch-wallet': ['CREATE'] }), false, false).requestTopup).toBe(false);
    expect(financeAccess(can({ 'topup-requests': ['CREATE'] }), false, false).requestTopup).toBe(true);
  });

  it('the top-up list link and approve / reject follow Top-up Requests', () => {
    const a = financeAccess(can({ 'topup-requests': ['READ'] }), false, false);
    expect(a.viewTopups).toBe(true);
    expect(a.decideTopup).toBe(false);
    expect(financeAccess(can({ 'topup-requests': ['UPDATE'] }), false, false).decideTopup).toBe(true);
  });

  it('export follows Download on that screen', () => {
    const a = financeAccess(can({ 'wallet-transactions': ['READ', 'DOWNLOAD'] }), false, false);
    expect(a.exportTransactions).toBe(true);
    expect(a.exportRechargeReport).toBe(false);
  });
});
