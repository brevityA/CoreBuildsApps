/** The ticker's speed in words: nobody thinks in pixels per second. */
export function speedWord(pxPerSec) {
  const v = Number(pxPerSec) || 0;
  if (v < 40) return 'Slow';
  if (v < 65) return 'Normal';
  if (v < 90) return 'Fast';
  return 'Very fast';
}
