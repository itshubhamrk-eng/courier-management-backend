import { describe, expect, it } from 'vitest';
import { RATE_NOT_SET_BLOCKED, RATE_NOT_SET_NOTE, rateNotSetState } from './rate-not-set.util';

describe('rateNotSetState', () => {
  it('is null when no response says the rate is missing', () => {
    expect(rateNotSetState(true, null, null)).toBeNull();
    expect(rateNotSetState(true, {}, { rateNotSet: false })).toBeNull();
  });

  it('lets a TBB booking through with a note when either response has no rate', () => {
    expect(rateNotSetState(true, { rateNotSet: true }, null)).toBe('note');
    expect(rateNotSetState(true, null, { rateNotSet: true })).toBe('note');
  });

  it('keeps a non-TBB booking blocked as before', () => {
    expect(rateNotSetState(false, { rateNotSet: true }, null)).toBe('blocked');
  });

  it('says what will happen in plain words', () => {
    expect(RATE_NOT_SET_NOTE).toBe('No rate set for this customer on this route — it will be booked as Rate Not Setup and priced automatically once the rate is added.');
    expect(RATE_NOT_SET_BLOCKED).toContain('No rate');
  });
});
