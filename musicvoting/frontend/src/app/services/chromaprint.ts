/**
 * Chromaprint fingerprints in the browser (design D5, plan A). Uses the original C Chromaprint
 * compiled to WebAssembly from `@unimusic/chromaprint` (MIT), but loads its module factory
 * directly: the package's own entry point uses top-level await, which the test build cannot
 * bundle. Decoding uses an OfflineAudioContext, so no audio device is opened per file.
 */

/** Same as fpcalc: the first 120 seconds are enough for AcoustID. */
const MAX_SECONDS = 120;

interface ChromaprintModule {
  HEAP16: Int16Array;
  HEAP32: Int32Array;
  _malloc(size: number): number;
  _free(ptr: number): void;
  _chromaprint_new(algorithm: number): number;
  _chromaprint_start(ctx: number, sampleRate: number, channels: number): number;
  _chromaprint_feed(ctx: number, data: number, size: number): number;
  _chromaprint_finish(ctx: number): number;
  _chromaprint_get_fingerprint(ctx: number, out: number): number;
  _chromaprint_free(ctx: number): void;
  UTF8ToString(ptr: number): string;
}

let modulePromise: Promise<ChromaprintModule> | null = null;

/**
 * Loads the WebAssembly module once. `chromaprint.wasm` is copied to the root of the build
 * (angular.json assets), so it is looked up relative to the page, not to the JS chunk: by
 * default Emscripten looks next to the chunk, which only works while both share a folder
 * (not in the Karma test run, where chunks are served from /base/).
 */
function loadModule(): Promise<ChromaprintModule> {
  modulePromise ??= import('@unimusic/chromaprint/dist/chromaprint.js')
    .then(m => (m.default as unknown as (options: object) => Promise<ChromaprintModule>)({
      locateFile: (path: string) => new URL(path, document.baseURI).href,
    }));
  return modulePromise;
}

/** Decodes an audio file to interleaved 16-bit PCM (at most the first 120 s). */
async function decode(buffer: ArrayBuffer): Promise<{ pcm: Int16Array; sampleRate: number; channels: number; duration: number }> {
  const ctx = new OfflineAudioContext(1, 1, 44100);
  const audio = await ctx.decodeAudioData(buffer);
  const channels = audio.numberOfChannels;
  const frames = Math.min(audio.length, MAX_SECONDS * audio.sampleRate);
  const pcm = new Int16Array(frames * channels);
  for (let c = 0; c < channels; c++) {
    const data = audio.getChannelData(c);
    for (let i = 0; i < frames; i++) {
      const s = Math.max(-1, Math.min(1, data[i]));
      pcm[i * channels + c] = s * 32767;
    }
  }
  return { pcm, sampleRate: audio.sampleRate, channels, duration: audio.duration };
}

/**
 * Computes the compressed AcoustID fingerprint of an audio file and its length in seconds.
 * Throws when the file cannot be decoded.
 */
export async function chromaprint(buffer: ArrayBuffer): Promise<{ fingerprint: string; durationSeconds: number }> {
  const [module, audio] = await Promise.all([loadModule(), decode(buffer)]);
  const ctx = module._chromaprint_new(1); // algorithm TEST2, the AcoustID default
  if (!ctx) throw new Error('Chromaprint context failed');
  const dataPtr = module._malloc(audio.pcm.length * 2);
  try {
    module.HEAP16.set(audio.pcm, dataPtr / 2);
    if (!module._chromaprint_start(ctx, audio.sampleRate, audio.channels)
      || !module._chromaprint_feed(ctx, dataPtr, audio.pcm.length)
      || !module._chromaprint_finish(ctx)) {
      throw new Error('Chromaprint failed');
    }
    const outPtr = module._malloc(4);
    try {
      if (!module._chromaprint_get_fingerprint(ctx, outPtr)) throw new Error('No fingerprint');
      const strPtr = module.HEAP32[outPtr / 4];
      const fingerprint = module.UTF8ToString(strPtr);
      module._free(strPtr);
      return { fingerprint, durationSeconds: Math.round(audio.duration) };
    } finally {
      module._free(outPtr);
    }
  } finally {
    module._free(dataPtr);
    module._chromaprint_free(ctx);
  }
}
