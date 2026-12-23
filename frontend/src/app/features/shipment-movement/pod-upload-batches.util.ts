/** The server takes at most 25 MB per upload (Spring multipart and the frontend nginx). */
export const POD_UPLOAD_BATCH_BYTES = 20 * 1024 * 1024;

/**
 * Splits picked POD photos into groups that each stay under {@code maxBytes}, in their original
 * order, so a big batch of phone photos goes up as several uploads instead of one that the server
 * refuses. A single photo over the limit still goes alone, so the server reports it by name.
 */
export function podUploadBatches(photos: File[], maxBytes: number): File[][] {
  const groups: File[][] = [];
  let current: File[] = [];
  let size = 0;
  for (const photo of photos) {
    if (current.length && size + photo.size > maxBytes) {
      groups.push(current);
      current = [];
      size = 0;
    }
    current.push(photo);
    size += photo.size;
  }
  if (current.length) groups.push(current);
  return groups;
}
