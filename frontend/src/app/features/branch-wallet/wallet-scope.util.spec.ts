import { describe, expect, it } from 'vitest';
import { canPickWalletBranch } from './wallet-scope.util';

describe('canPickWalletBranch', () => {
  it('lets a company admin and a finance user pick any branch', () => {
    expect(canPickWalletBranch(['COMPANY_ADMIN'])).toBe(true);
    expect(canPickWalletBranch(['FINANCE_USER'])).toBe(true);
    expect(canPickWalletBranch(['OPS_MNGR', 'FINANCE_USER'])).toBe(true);
  });
  it('keeps everyone else on their own branch', () => {
    expect(canPickWalletBranch(['BRANCH_MANAGER'])).toBe(false);
    expect(canPickWalletBranch(['ACCOUNTS'])).toBe(false);
    expect(canPickWalletBranch([])).toBe(false);
  });
});
