import { describe, expect, it } from 'vitest';
import { podUploadBatches } from './pod-upload-batches.util';

const file = (name: string, mb: number) => ({ name, size: mb * 1024 * 1024 }) as File;

describe('podUploadBatches', () => {
  it('splits photos into groups that each stay under the size limit', () => {
    const photos = [file('a', 8), file('b', 8), file('c', 8), file('d', 3)];
    const groups = podUploadBatches(photos, 20 * 1024 * 1024);
    expect(groups.map((g) => g.map((f) => f.name))).toEqual([['a', 'b'], ['c', 'd']]);
  });

  it('keeps the original order of the photos', () => {
    const photos = [file('1', 1), file('2', 1), file('3', 1)];
    expect(podUploadBatches(photos, 20 * 1024 * 1024).flat().map((f) => f.name)).toEqual(['1', '2', '3']);
  });

  it('sends a single photo bigger than the limit on its own, so the server can report it', () => {
    const photos = [file('small', 1), file('huge', 30), file('next', 1)];
    expect(podUploadBatches(photos, 20 * 1024 * 1024).map((g) => g.map((f) => f.name)))
      .toEqual([['small'], ['huge'], ['next']]);
  });

  it('returns no groups for no photos', () => {
    expect(podUploadBatches([], 20 * 1024 * 1024)).toEqual([]);
  });
});
