import { Injectable, inject, signal } from '@angular/core';
import { lastValueFrom } from 'rxjs';
import { FolderAccessService, LocalFile } from './folder-access';
import { LocalLibraryApi, LocalTrackUpload } from './local-library';
import { chromaprint } from './chromaprint';

/** Catalogue entries per upload request (the backend accepts at most 200). */
export const UPLOAD_BATCH = 200;
/** Fingerprints sent per request. */
export const FINGERPRINT_BATCH = 10;
/** Bytes hashed for the checksum (design D4): fast even for large WAV files. */
const HASH_BYTES = 1024 * 1024;
/** Thumbnail edge in px (design D10). */
const THUMB_PX = 200;

/** Artist, title and album guessed from a path. */
export interface NameGuess {
  artist: string | null;
  title: string | null;
  album: string | null;
}

/** Progress of a scan, for the setup page. */
export interface ScanProgress {
  phase: 'idle' | 'reading' | 'fingerprinting' | 'done';
  read: number;
  total: number;
  fingerprinted: number;
  fingerprintTotal: number;
  limitReached: boolean;
}

/** Any leading track number ("11 ", "01. ", "1-02 "): used for "Album/NN Titel" files. */
const TRACK_NUMBER = /^\s*(?:\d{1,3}[-.]\s*)?\d{1,3}\s*(?:[-._)]\s*|\s+)/;
/**
 * Only unambiguous track numbers before "Künstler - Titel": with a separator ("03 - ", "03. ")
 * or a leading zero ("03 "), so "50 Cent - In Da Club" keeps its artist.
 */
const STRICT_TRACK_NUMBER = /^\s*(?:\d{1,3}[-.]\s*)?(?:\d{1,3}\s*[-._)]\s*|0\d{1,2}\s+)/;
const BRACKET_JUNK = /\s*\[[^\]]*\]\s*/g;
const DASH = /\s+[-–—]\s+/;

/** "02 - Bohemian_Rhapsody [HQ]" → "Bohemian Rhapsody": underscores, [..] parts and track numbers go. */
function cleanName(name: string): string {
  return name.replace(/_/g, ' ').replace(BRACKET_JUNK, ' ').replace(/\s+/g, ' ').trim();
}

/**
 * Guesses artist/title/album from the file and folder names (design D5 step 1), for files
 * without usable tags. Recognised patterns:
 * - "Künstler - Titel.mp3" (also with a leading track number, en/em dash, underscores)
 * - "Künstler/Album/03 Titel.mp3"
 * Anything else stays unknown; the fingerprint may still identify it.
 */
export function guessFromPath(relativePath: string): NameGuess {
  const parts = relativePath.split('/').filter(p => p.length > 0);
  const fileName = parts[parts.length - 1] ?? '';
  const base = fileName.replace(/\.[^.]+$/, '');
  const folders = parts.slice(0, -1).map(cleanName);
  const cleaned = cleanName(base);
  const withoutNumber = cleaned.replace(TRACK_NUMBER, '').trim();

  const dashed = cleaned.replace(STRICT_TRACK_NUMBER, '').trim().split(DASH);
  if (dashed.length >= 2 && dashed[0] && dashed.slice(1).join(' - ')) {
    return {
      artist: dashed[0].trim(),
      title: dashed.slice(1).join(' - ').trim(),
      album: folders.length >= 1 && folders[folders.length - 1] !== dashed[0].trim() ? folders[folders.length - 1] : null,
    };
  }
  if (folders.length >= 2 && withoutNumber && withoutNumber !== cleaned) {
    return { artist: folders[folders.length - 2], title: withoutNumber, album: folders[folders.length - 1] };
  }
  return { artist: null, title: null, album: null };
}

/** SHA-256 over the first 1 MB plus the size, hex encoded: finds identical files and is the recognition cache key (design D4). */
export async function contentHash(file: Blob): Promise<string | null> {
  try {
    const head = await file.slice(0, HASH_BYTES).arrayBuffer();
    const sizeBytes = new TextEncoder().encode(`|${file.size}`);
    const data = new Uint8Array(head.byteLength + sizeBytes.byteLength);
    data.set(new Uint8Array(head), 0);
    data.set(sizeBytes, head.byteLength);
    const digest = await crypto.subtle.digest('SHA-256', data);
    return Array.from(new Uint8Array(digest)).map(b => b.toString(16).padStart(2, '0')).join('');
  } catch {
    return null;
  }
}

/** Scales an embedded cover to a 200 px JPEG and returns its base64 data, or null. */
async function thumbnail(data: Uint8Array, format: string): Promise<string | null> {
  try {
    const bitmap = await createImageBitmap(new Blob([data as BlobPart], { type: format }));
    const canvas = document.createElement('canvas');
    canvas.width = THUMB_PX;
    canvas.height = THUMB_PX;
    const ctx = canvas.getContext('2d');
    if (!ctx) return null;
    // "cover" fit: crop the longer side so the square is filled.
    const scale = Math.max(THUMB_PX / bitmap.width, THUMB_PX / bitmap.height);
    const w = bitmap.width * scale;
    const h = bitmap.height * scale;
    ctx.drawImage(bitmap, (THUMB_PX - w) / 2, (THUMB_PX - h) / 2, w, h);
    const url = canvas.toDataURL('image/jpeg', 0.8);
    return url.slice(url.indexOf(',') + 1);
  } catch {
    return null;
  }
}

/**
 * Reads the chosen folder and fills the party catalogue (design D5): tags and names are
 * uploaded first so guests can search within seconds, then songs without a name are fingerprinted in the
 * background and sent to the backend, which asks AcoustID. Files are only read, never changed.
 */
@Injectable({ providedIn: 'root' })
export class TrackRecognitionService {
  private api = inject(LocalLibraryApi);
  private folder = inject(FolderAccessService);

  readonly progress = signal<ScanProgress>({
    phase: 'idle', read: 0, total: 0, fingerprinted: 0, fingerprintTotal: 0, limitReached: false,
  });

  /** Set by the player while a song starts, so fingerprinting does not make it stutter. */
  private paused = false;
  private runId = 0;

  /**
   * Called by the TV player around a song start: fingerprinting decodes audio and could make
   * the start stutter.
   */
  pauseFingerprinting(paused: boolean): void {
    this.paused = paused;
  }

  /**
   * Uploads the catalogue in batches and then fingerprints the files whose recognition is still
   * pending. A new call cancels the background part of the previous one.
   */
  async scan(partyId: string, files: LocalFile[], totalAudioFiles: number): Promise<void> {
    const run = ++this.runId;
    this.progress.set({
      phase: 'reading', read: 0, total: files.length, fingerprinted: 0, fingerprintTotal: 0,
      limitReached: totalAudioFiles > files.length,
    });
    for (let i = 0; i < files.length; i += UPLOAD_BATCH) {
      const batch = files.slice(i, i + UPLOAD_BATCH);
      const uploads = await Promise.all(batch.map(f => this.describe(f)));
      const result = await lastValueFrom(this.api.upload(partyId, uploads, totalAudioFiles));
      this.folder.registerIds(result.tracks);
      this.progress.update(p => ({
        ...p, read: Math.min(files.length, i + batch.length), limitReached: p.limitReached || result.limitReached,
      }));
    }
    await this.fingerprintPending(partyId, files, run);
  }

  /** After a reload: only files the catalogue does not know yet are read again (design D6). */
  async reattach(partyId: string, files: LocalFile[], totalAudioFiles: number): Promise<void> {
    const result = await lastValueFrom(this.api.reattach(partyId, files.map(f => f.fileKey)));
    this.folder.registerIds(result.tracks);
    const unknown = new Set(result.unknownFileKeys);
    const fresh = files.filter(f => unknown.has(f.fileKey));
    if (fresh.length > 0) {
      await this.scan(partyId, fresh, totalAudioFiles);
    } else {
      await this.fingerprintPending(partyId, files, ++this.runId);
    }
  }

  /** Builds the upload entry of one file: tags first, file name as fallback. */
  async describe(f: LocalFile): Promise<LocalTrackUpload> {
    const guess = guessFromPath(f.relativePath);
    let artist: string | null = null;
    let title: string | null = null;
    let album: string | null = null;
    let durationMs: number | null = null;
    let cover: string | null = null;
    try {
      const { parseBlob } = await import('music-metadata');
      const meta = await parseBlob(f.file, { duration: false });
      artist = meta.common.artist?.trim() || null;
      title = meta.common.title?.trim() || null;
      album = meta.common.album?.trim() || null;
      durationMs = meta.format.duration ? Math.round(meta.format.duration * 1000) : null;
      const picture = meta.common.picture?.[0];
      if (picture) {
        cover = await thumbnail(picture.data, picture.format);
      }
    } catch {
      // Unreadable tags: fall back to the file name below.
    }
    const fromTags = !!artist && !!title;
    return {
      fileKey: f.fileKey,
      contentHash: await contentHash(f.file),
      mimeType: f.mimeType,
      playable: f.playable,
      durationMs,
      artist: fromTags ? artist : guess.artist,
      title: fromTags ? title : guess.title,
      album: album ?? guess.album,
      source: fromTags ? 'TAG' : guess.artist && guess.title ? 'FILENAME' : 'UNKNOWN',
      cover,
    };
  }

  /** Fingerprints every file whose recognition the backend still reports as pending. */
  private async fingerprintPending(partyId: string, files: LocalFile[], run: number): Promise<void> {
    const status = await lastValueFrom(this.api.status(partyId));
    if (!status.acoustidConfigured) {
      this.progress.update(p => ({ ...p, phase: 'done' }));
      return;
    }
    const list = await lastValueFrom(this.api.list(partyId));
    const pendingIds = new Set(list.tracks.filter(t => t.fingerprintState === 'PENDING' && t.status !== 'MISSING').map(t => t.id));
    const byKey = new Map(files.map(f => [f.fileKey, f]));
    const todo = list.tracks.filter(t => pendingIds.has(t.id) && byKey.has(t.fileKey));
    this.progress.update(p => ({ ...p, phase: 'fingerprinting', fingerprinted: 0, fingerprintTotal: todo.length }));

    let batch: { trackId: string; fingerprint: string; durationSeconds: number }[] = [];
    for (const t of todo) {
      if (run !== this.runId) return;
      while (this.paused) {
        await new Promise(r => setTimeout(r, 500));
      }
      const f = byKey.get(t.fileKey)!;
      const fp = await this.fingerprint(f.file);
      if (fp) {
        batch.push({ trackId: t.id, fingerprint: fp.fingerprint, durationSeconds: fp.durationSeconds });
      }
      this.progress.update(p => ({ ...p, fingerprinted: p.fingerprinted + 1 }));
      if (batch.length >= FINGERPRINT_BATCH) {
        await lastValueFrom(this.api.sendFingerprints(partyId, batch)).catch(() => undefined);
        batch = [];
      }
    }
    if (batch.length > 0) {
      await lastValueFrom(this.api.sendFingerprints(partyId, batch)).catch(() => undefined);
    }
    if (run === this.runId) {
      this.progress.update(p => ({ ...p, phase: 'done' }));
    }
  }

  /** Chromaprint over the first 120 s, computed in the browser (design D5, plan A). */
  async fingerprint(file: File): Promise<{ fingerprint: string; durationSeconds: number } | null> {
    try {
      return await chromaprint(await file.arrayBuffer());
    } catch {
      return null;
    }
  }
}
