import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';

/** One file as the TV browser describes it (tags / file name, playable flag, small cover). */
export interface LocalTrackUpload {
  fileKey: string;
  contentHash: string | null;
  mimeType: string;
  playable: boolean;
  durationMs: number | null;
  artist: string | null;
  title: string | null;
  album: string | null;
  source: 'TAG' | 'FILENAME' | 'UNKNOWN';
  /** Base64 JPEG thumbnail (max. 200 x 200 px) or null. */
  cover: string | null;
}

/** Answer of a catalogue upload batch. */
export interface UploadResult {
  created: number;
  updated: number;
  rejected: number;
  limitReached: boolean;
  /** fileKey → track id of every catalogue entry of the party. */
  tracks: Record<string, string>;
}

/**
 * Answer when a reloaded TV attaches the folder again: files are matched by `fileKey`, and
 * `unknownFileKeys` are new files that still need to be read.
 */
export interface ReattachResult {
  matched: number;
  missing: number;
  unknownFileKeys: string[];
  tracks: Record<string, string>;
}

/** Counters of the folder scan for the setup page and the host's song list. */
export interface LibraryStatus {
  total: number;
  visible: number;
  unknown: number;
  problems: number;
  duplicates: number;
  fingerprintPending: number;
  fingerprinted: number;
  acoustidConfigured: boolean;
  maxTracks: number;
  playerReady: boolean;
}

/** Why a song is or is not visible to guests; see `STATUS_REASON` for the host's wording. */
export type LocalTrackStatus = 'OK' | 'UNKNOWN' | 'UNPLAYABLE' | 'MISSING' | 'DUPLICATE' | 'FAILED';

/** A catalogue entry as the host's song list shows it. */
export interface HostLocalTrack {
  id: string;
  fileKey: string;
  artist: string | null;
  title: string | null;
  album: string | null;
  source: 'TAG' | 'FILENAME' | 'FINGERPRINT' | 'HOST' | 'UNKNOWN';
  status: LocalTrackStatus;
  fingerprintState: 'PENDING' | 'DONE' | 'NO_MATCH' | 'SKIPPED';
  coverUrl: string | null;
}

/** What the TV should play after its start click (current song and position). */
export interface ResumeState {
  trackId: string;
  uri: string;
  positionMs: number;
  paused: boolean;
}

/** Why a song is hidden from guests, in the host's words (local-library spec). */
export const STATUS_REASON: Record<LocalTrackStatus, string | null> = {
  OK: null,
  UNKNOWN: 'Unbekannt',
  UNPLAYABLE: 'In diesem Browser nicht abspielbar',
  MISSING: 'Datei fehlt',
  DUPLICATE: 'Doppelt',
  FAILED: 'Konnte nicht abgespielt werden',
};

/**
 * REST client for the catalogue of a local folder party (change add-local-folder-provider).
 * The host PIN header is added by the app's HTTP interceptor.
 */
@Injectable({ providedIn: 'root' })
export class LocalLibraryApi {
  private http = inject(HttpClient);

  /**
   * Uploads one batch of file descriptions (metadata only, never audio).
   *
   * @param totalFiles audio files in the whole folder, so the backend can report the song limit
   */
  upload(partyId: string, tracks: LocalTrackUpload[], totalFiles: number): Observable<UploadResult> {
    return this.http.post<UploadResult>(`/api/party/${partyId}/local/tracks`, { tracks, totalFiles });
  }

  /** After a reload: matches the folder's files to the stored catalogue without a new scan. */
  reattach(partyId: string, fileKeys: string[]): Observable<ReattachResult> {
    return this.http.post<ReattachResult>(`/api/party/${partyId}/local/reattach`, { fileKeys });
  }

  /** Sends computed fingerprints; the backend looks them up at AcoustID in the background. */
  sendFingerprints(partyId: string, items: { trackId: string; fingerprint: string; durationSeconds: number }[]):
    Observable<{ queued: number; configured: boolean }> {
    return this.http.post<{ queued: number; configured: boolean }>(`/api/party/${partyId}/local/fingerprints`, items);
  }

  /** Current scan and recognition counters. */
  status(partyId: string): Observable<LibraryStatus> {
    return this.http.get<LibraryStatus>(`/api/party/${partyId}/local/status`);
  }

  /** Every catalogue entry with its status, for the host's song list. */
  list(partyId: string): Observable<{ tracks: HostLocalTrack[] }> {
    return this.http.get<{ tracks: HostLocalTrack[] }>(`/api/party/${partyId}/local/tracks`);
  }

  /**
   * Host correction of artist, title and album; only for this party, and later automatic
   * recognition does not overwrite it.
   */
  correct(partyId: string, trackId: string, values: { artist: string; title: string; album: string }):
    Observable<HostLocalTrack> {
    return this.http.patch<HostLocalTrack>(`/api/party/${partyId}/local/tracks/${trackId}`, values);
  }

  /** Reports the TV as ready to play; answers with the song to resume, if one was playing. */
  playerReady(partyId: string): Observable<{ ready: boolean; current: ResumeState | null }> {
    return this.http.post<{ ready: boolean; current: ResumeState | null }>(`/api/party/${partyId}/local/player/ready`, {});
  }

  /** Reports a song the TV cannot play; the backend skips it and hides it from guests. */
  playbackFailed(partyId: string, trackId: string): Observable<unknown> {
    return this.http.post(`/api/party/${partyId}/local/playback/failed`, { trackId });
  }
}
