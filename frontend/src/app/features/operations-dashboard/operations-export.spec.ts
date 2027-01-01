import { operationsWorkbook, OperationsSummary } from './operations-export';

describe('operationsWorkbook — vendor code hidden (owner, 2027-01-01)', () => {
  const summary: OperationsSummary = {
    stages: [{ stage: 'BOOKED', label: 'Booked', count: 3 }],
    branches: [
      { branchId: 'c1', branchCode: 'CP-AKLJ', branchName: 'AKLUJ', counts: { BOOKED: 1 } },
      { branchId: 'v1', branchCode: 'VND-HYD', branchName: 'Hyderabad Express', counts: { BOOKED: 2 } }
    ]
  };

  it('leaves the Branch Code cell blank for a vendor row only', () => {
    const [, branches] = operationsWorkbook(summary, null, [], (b) => b.branchId === 'v1');
    expect(branches.rows[0][2]).toBe('CP-AKLJ');
    expect(branches.rows[1][2]).toBe('');
  });

  it('keeps every code when no vendor check is given', () => {
    const [, branches] = operationsWorkbook(summary, null, []);
    expect(branches.rows[1][2]).toBe('VND-HYD');
  });
});
