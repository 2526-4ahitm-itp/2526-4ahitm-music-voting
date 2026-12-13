import { Injectable, PLATFORM_ID, inject } from '@angular/core';
import { isPlatformBrowser } from '@angular/common';

/** At most this many audio files are used (local-library spec "Folder Size Is Limited to 5000 Songs"). */
export const MAX_LOCAL_TRACKS = 5000;

/** Audio file extensions and their MIME types; whether the browser plays them is checked separately. */
export const AUDIO_TYPES: Record<string, string> = {
  mp3: 'audio/mpeg',
  wav: 'audio/wav',
  m4a: 'audio/mp4',
  aac: 'audio/aac',
  flac: 'audio/flac',
  ogg: 'audio/ogg',
  oga: 'audio/ogg',
  opus: 'audio/ogg; codecs=opus',
  webm: 'audio/webm',
};

/** One audio file of the chosen folder. The file itself never leaves the browser. */
export interface LocalFile {
  /** "relative/path.mp3|size": finds the file again after a reload (design D4). */
  fileKey: string;
  relativePath: string;
  size: number;
  mimeType: string;
  /** canPlayType said "probably" or "maybe" in this browser (design D7). */
  playable: boolean;
  file: File;
}

/** Result of reading a folder: the usable files and how many audio files there were in total. */
export interface FolderContent {
  files: LocalFile[];
  totalAudioFiles: number;
}

/** Minimal shape of the File System Access API we use (read-only). */
interface DirectoryHandle {
  kind: 'directory';
  name: string;
  values(): AsyncIterable<DirectoryHandle | FileHandle>;
  queryPermission?(options: { mode: 'read' }): Promise<PermissionState>;
  requestPermission?(options: { mode: 'read' }): Promise<PermissionState>;
}
interface FileHandle {
  kind: 'file';
  name: string;
  getFile(): Promise<File>;
}

export function extensionOf(path: string): string {
  const dot = path.lastIndexOf('.');
  return dot < 0 ? '' : path.slice(dot + 1).toLowerCase();
}

/** True for file types the scan looks at; everything else in the folder is ignored silently. */
export function isAudioPath(path: string): boolean {
  return extensionOf(path) in AUDIO_TYPES;
}

/**
 * Identifies a file of the folder across reloads: relative path plus size, so a file that was
 * replaced by one with the same name but another size is read again.
 */
export function fileKeyOf(relativePath: string, size: number): string {
  return `${relativePath}|${size}`;
}

/**
 * Chooses the music folder of a local party and keeps its files in memory for playback
 * (design D3, "variant C"). Access is always read-only: Chrome and Edge use
 * `showDirectoryPicker({ mode: 'read' })` and remember the folder in IndexedDB; Firefox and
 * Safari use `<input webkitdirectory>` and the host picks the folder again after a reload.
 * No API that can write, rename or delete is ever requested.
 */
@Injectable({ providedIn: 'root' })
export class FolderAccessService {
  private platformId = inject(PLATFORM_ID);
  private filesByKey = new Map<string, File>();
  private keyById = new Map<string, string>();

  /** Chrome/Edge: the folder can be remembered across reloads. */
  supportsRememberedFolder(): boolean {
    return isPlatformBrowser(this.platformId)
      && typeof (window as unknown as { showDirectoryPicker?: unknown }).showDirectoryPicker === 'function';
  }

  /**
   * Opens the folder dialog. Must run inside the click handler of a button (browsers only open
   * pickers on a user gesture).
   */
  async pickFolder(partyId: string): Promise<FolderContent> {
    if (this.supportsRememberedFolder()) {
      const picker = (window as unknown as { showDirectoryPicker: (o: object) => Promise<DirectoryHandle> }).showDirectoryPicker;
      const handle = await picker({ mode: 'read', id: 'musicvoting-folder' });
      await this.saveHandle(partyId, handle);
      return this.collect(await this.listHandle(handle, ''));
    }
    return this.collect(await this.pickWithInput());
  }

  /**
   * Chrome/Edge after a reload: is a remembered folder there, and may we read it without asking?
   * Returns 'granted', 'prompt' (one click on "Zugriff erlauben" needed) or 'none'.
   */
  async rememberedFolderState(partyId: string): Promise<'granted' | 'prompt' | 'none'> {
    if (!this.supportsRememberedFolder()) return 'none';
    const handle = await this.loadHandle(partyId);
    if (!handle?.queryPermission) return 'none';
    const state = await handle.queryPermission({ mode: 'read' });
    return state === 'granted' ? 'granted' : 'prompt';
  }

  /** Reopens the remembered folder (asks for read permission once; needs a user gesture). */
  async reopenRememberedFolder(partyId: string): Promise<FolderContent | null> {
    const handle = await this.loadHandle(partyId);
    if (!handle) return null;
    const state = handle.requestPermission ? await handle.requestPermission({ mode: 'read' }) : 'granted';
    if (state !== 'granted') return null;
    return this.collect(await this.listHandle(handle, ''));
  }

  /** Remembers which track id belongs to which file, from the backend's upload/reattach answer. */
  registerIds(tracks: Record<string, string>): void {
    for (const [fileKey, id] of Object.entries(tracks)) {
      this.keyById.set(id, fileKey);
    }
  }

  /** The file to play for a track id, or null when it is not in the chosen folder. */
  fileForTrack(trackId: string): File | null {
    const key = this.keyById.get(trackId);
    return key ? this.filesByKey.get(key) ?? null : null;
  }

  /** True once a folder has been chosen in this page load. */
  hasFolder(): boolean {
    return this.filesByKey.size > 0;
  }

  /** Turns raw folder entries into the sorted, limited list of audio files and keeps them for playback. */
  collect(entries: { path: string; file: File }[]): FolderContent {
    const audio = entries
      .filter(e => isAudioPath(e.path))
      .sort((a, b) => a.path.localeCompare(b.path));
    const probe = isPlatformBrowser(this.platformId) ? document.createElement('audio') : null;
    const files = audio.slice(0, MAX_LOCAL_TRACKS).map(({ path, file }) => {
      const mimeType = AUDIO_TYPES[extensionOf(path)];
      return {
        fileKey: fileKeyOf(path, file.size),
        relativePath: path,
        size: file.size,
        mimeType,
        playable: probe ? probe.canPlayType(mimeType) !== '' : false,
        file,
      };
    });
    this.filesByKey = new Map(files.map(f => [f.fileKey, f.file]));
    return { files, totalAudioFiles: audio.length };
  }

  /** Walks a directory handle recursively (all subfolders). */
  private async listHandle(dir: DirectoryHandle, prefix: string): Promise<{ path: string; file: File }[]> {
    const out: { path: string; file: File }[] = [];
    for await (const entry of dir.values()) {
      const path = prefix ? `${prefix}/${entry.name}` : entry.name;
      if (entry.kind === 'directory') {
        out.push(...await this.listHandle(entry, path));
      } else if (isAudioPath(entry.name)) {
        out.push({ path, file: await entry.getFile() });
      }
    }
    return out;
  }

  /** Firefox/Safari path: a hidden folder input, which is read-only as well. */
  private pickWithInput(): Promise<{ path: string; file: File }[]> {
    return new Promise((resolve, reject) => {
      const input = document.createElement('input');
      input.type = 'file';
      input.multiple = true;
      input.setAttribute('webkitdirectory', '');
      input.addEventListener('change', () => {
        const list = Array.from(input.files ?? []);
        if (list.length === 0) {
          reject(new DOMException('Kein Ordner gewählt', 'AbortError'));
          return;
        }
        // webkitRelativePath starts with the folder name itself; drop it so keys match the other path.
        resolve(list.map(file => ({ path: stripRoot((file as File & { webkitRelativePath?: string }).webkitRelativePath || file.name), file })));
      });
      input.addEventListener('cancel', () => reject(new DOMException('Kein Ordner gewählt', 'AbortError')));
      input.click();
    });
  }

  // --- IndexedDB: remember the folder handle per party (Chrome/Edge only) ---

  private openDb(): Promise<IDBDatabase> {
    return new Promise((resolve, reject) => {
      const req = indexedDB.open('musicvoting-local', 1);
      req.onupgradeneeded = () => req.result.createObjectStore('folders');
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
  }

  private async saveHandle(partyId: string, handle: DirectoryHandle): Promise<void> {
    try {
      const db = await this.openDb();
      await new Promise<void>((resolve, reject) => {
        const tx = db.transaction('folders', 'readwrite');
        tx.objectStore('folders').put(handle, partyId);
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error);
      });
    } catch {
      // Remembering is a convenience; without it the host picks the folder again after a reload.
    }
  }

  private async loadHandle(partyId: string): Promise<DirectoryHandle | null> {
    try {
      const db = await this.openDb();
      return await new Promise((resolve, reject) => {
        const req = db.transaction('folders', 'readonly').objectStore('folders').get(partyId);
        req.onsuccess = () => resolve((req.result as DirectoryHandle) ?? null);
        req.onerror = () => reject(req.error);
      });
    } catch {
      return null;
    }
  }
}

/** "Musik/Queen/song.mp3" → "Queen/song.mp3" (the chosen folder's own name is not part of the key). */
export function stripRoot(path: string): string {
  const slash = path.indexOf('/');
  return slash < 0 ? path : path.slice(slash + 1);
}
