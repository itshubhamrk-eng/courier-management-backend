import { Customer } from '@core/models/customer.model';
import { childCandidates } from './add-child-customers-dialog';

const customer = (id: string, parentCustomerId: string | null = null) =>
  ({ id, customerCode: id.toUpperCase(), displayName: id, customerType: 'BUSINESS', mobile: '', status: 'ACTIVE',
     version: 0, parentCustomerId }) as Customer;

/** Who the "Add child customers" dialog offers. */
describe('childCandidates', () => {
  const data = { parentId: 'head', parentName: 'Head', currentChildIds: ['kid'] };

  it('leaves out the parent, its current children and other parents', () => {
    const all = [customer('head'), customer('kid', 'head'), customer('other-head'), customer('depot')];
    expect(childCandidates(all, data, new Set(['head', 'other-head'])).map((c) => c.id)).toEqual(['depot']);
  });

  it('still offers a customer under another parent, so it can be moved', () => {
    const all = [customer('moved', 'other-head')];
    expect(childCandidates(all, data, new Set(['other-head'])).map((c) => c.id)).toEqual(['moved']);
  });
});
