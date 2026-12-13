import { chromaprint } from './chromaprint';

/**
 * A mono 16-bit PCM WAV with a tone that changes pitch every half second, so Chromaprint has
 * something to describe (a constant tone or silence gives an almost empty fingerprint).
 */
function toneWav(seconds: number, sampleRate = 11025): ArrayBuffer {
  const samples = seconds * sampleRate;
  const buffer = new ArrayBuffer(44 + samples * 2);
  const view = new DataView(buffer);
  const text = (offset: number, s: string) => [...s].forEach((c, i) => view.setUint8(offset + i, c.charCodeAt(0)));
  text(0, 'RIFF');
  view.setUint32(4, 36 + samples * 2, true);
  text(8, 'WAVE');
  text(12, 'fmt ');
  view.setUint32(16, 16, true);
  view.setUint16(20, 1, true); // PCM
  view.setUint16(22, 1, true); // mono
  view.setUint32(24, sampleRate, true);
  view.setUint32(28, sampleRate * 2, true);
  view.setUint16(32, 2, true);
  view.setUint16(34, 16, true);
  text(36, 'data');
  view.setUint32(40, samples * 2, true);
  const notes = [262, 330, 392, 523, 440, 349];
  for (let i = 0; i < samples; i++) {
    const freq = notes[Math.floor(i / (sampleRate / 2)) % notes.length];
    view.setInt16(44 + i * 2, Math.sin((2 * Math.PI * freq * i) / sampleRate) * 12000, true);
  }
  return buffer;
}

/**
 * Chromaprint in the browser (WebAssembly + Web Audio decoding). Runs against the real library
 * in headless Chrome, so a broken wasm load or decode step shows up here and not only at a party.
 */
describe('chromaprint', () => {
  it('computes a compressed fingerprint and the length of a WAV file', async () => {
    const result = await chromaprint(toneWav(6));

    // Compressed AcoustID fingerprints are URL-safe base64 and start with "AQ".
    expect(result.fingerprint).toMatch(/^AQ[A-Za-z0-9_-]+$/);
    expect(result.fingerprint.length).toBeGreaterThan(20);
    expect(result.durationSeconds).toBe(6);
  });

  it('gives the same fingerprint for the same audio', async () => {
    const a = await chromaprint(toneWav(4));
    const b = await chromaprint(toneWav(4));

    expect(a.fingerprint).toBe(b.fingerprint);
  });

  it('throws for data that is no audio', async () => {
    const notAudio = new TextEncoder().encode('this is not an audio file').buffer as ArrayBuffer;

    await expectAsync(chromaprint(notAudio)).toBeRejected();
  });
});
