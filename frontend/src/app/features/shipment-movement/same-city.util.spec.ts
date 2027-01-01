import { isSameCity } from './same-city.util';

describe('isSameCity', () => {
  it('compares the city, not the area', () => {
    expect(isSameCity('Pune', 'Shivajinagar, Pune')).toBe(true);
    expect(isSameCity('Hadapsar, PUNE', 'Kothrud, Pune ')).toBe(true);
    expect(isSameCity('Pune', 'Fort, Mumbai')).toBe(false);
    expect(isSameCity(null, '')).toBe(false);
  });
});
