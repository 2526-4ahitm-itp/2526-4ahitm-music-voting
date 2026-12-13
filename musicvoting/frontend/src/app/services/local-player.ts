import { Injectable, NgZone, inject, signal } from '@angular/core';
import { lastValueFrom } from 'rxjs';
import { FolderAccessService } from './folder-access';
import { LocalLibraryApi, ResumeState } from './local-library';
import { TrackRecognitionService } from './track-recognition';

/**
 * 0.05 s of silence as WAV (8 kHz, 8-bit mono, 400 samples), used to unlock audio on the start
 * click. It must contain real samples: Firefox rejects a WAV with an empty data chunk with
 * NotSupportedError, which looked like blocked sound and made "Party starten" fail forever.
 */
export const SILENT_WAV = 'data:audio/wav;base64,UklGRrQBAABXQVZFZm10IBAAAAABAAEAQB8AAEAfAAABAAgAZGF0YZABAACAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICA';

/** Playback state the TV page renders and relays to the host (same fields as the Spotify SDK path). */
export interface LocalPlaybackState {
  trackId: string | null;
  positionMs: number;
  durationMs: number;
  paused: boolean;
}

/**
 * Plays the songs of a local folder party on the TV (design D11). The backend decides what
 * plays and sends `local-play`, `local-pause` and `local-resume` over SSE; this service plays the
 * matching file from the chosen folder through an `<audio>` element and reports the song end
 * (→ next song) and files it cannot play (→ hidden for guests, next song).
 */
@Injectable({ providedIn: 'root' })
export class LocalPlayerService {
  private api = inject(LocalLibraryApi);
  private folder = inject(FolderAccessService);
  private recognition = inject(TrackRecognitionService);
  private zone = inject(NgZone);

  readonly state = signal<LocalPlaybackState>({ trackId: null, positionMs: 0, durationMs: 0, paused: true });

  /** Called when a song played to its end; the TV page then asks the backend for the next one. */
  onEnded: () => void = () => {};

  private audio: HTMLAudioElement | null = null;
  private objectUrl: string | null = null;
  private partyId: string | null = null;

  /** Creates the audio element. Tests pass a fake element. */
  attach(partyId: string, audio?: HTMLAudioElement): void {
    this.partyId = partyId;
    this.audio = audio ?? new Audio();
    this.audio.addEventListener('timeupdate', () => this.sync());
    this.audio.addEventListener('loadedmetadata', () => this.sync());
    this.audio.addEventListener('pause', () => this.sync());
    this.audio.addEventListener('play', () => this.sync());
    // Only the end of a real song advances the queue; the silent sound of the start click
    // also ends, and must not start a song nobody asked for.
    this.audio.addEventListener('ended', () => {
      if (this.state().trackId) {
        this.zone.run(() => this.onEnded());
      }
    });
    this.audio.addEventListener('error', () => this.fail());
  }

  /**
   * Makes the TV the party's playback device (design D12). Browsers only allow sound in a tab
   * that someone has clicked in. Opened from the setup in the same tab, that has already
   * happened, so this works without a click and the host starts the music with Play on the
   * dashboard. Returns false when the browser still blocks sound; then the TV shows the
   * "Party starten" button and calls this again from its click.
   */
  async unlock(): Promise<boolean> {
    if (!this.partyId || !this.audio) return false;
    if (!(await this.probeAudio())) {
      return false;
    }
    const res = await lastValueFrom(this.api.playerReady(this.partyId));
    if (res.current) {
      await this.resumeFrom(res.current);
    }
    return true;
  }

  /** Plays a short silent sound with sound on: succeeds only if this tab may play audio. */
  private async probeAudio(): Promise<boolean> {
    const audio = this.audio!;
    try {
      audio.muted = false;
      audio.src = SILENT_WAV;
      await audio.play();
      audio.pause();
      return true;
    } catch {
      return false;
    } finally {
      audio.removeAttribute('src');
      // The probe's events stored its ~50 ms length; it is no song, so leave no length behind.
      this.state.update(s => ({ ...s, positionMs: 0, durationMs: 0 }));
    }
  }

  /** Handles one SSE event of the party; returns true if it was a local playback command. */
  handleEvent(type: string, payload: Record<string, string>): boolean {
    if (type === 'local-play') {
      void this.play(payload['trackId'], Number(payload['positionMs'] ?? 0));
      return true;
    }
    if (type === 'local-resume') {
      void this.play(payload['trackId'], Number(payload['positionMs'] ?? 0));
      return true;
    }
    if (type === 'local-pause') {
      this.audio?.pause();
      return true;
    }
    return false;
  }

  /** Plays a track of the folder from a position (ms). */
  async play(trackId: string, positionMs: number): Promise<void> {
    if (!this.audio) return;
    const file = this.folder.fileForTrack(trackId);
    if (!file) {
      await this.reportFailed(trackId);
      return;
    }
    this.recognition.pauseFingerprinting(true);
    try {
      if (this.state().trackId !== trackId || !this.objectUrl) {
        if (this.objectUrl) URL.revokeObjectURL(this.objectUrl);
        this.objectUrl = URL.createObjectURL(file);
        this.audio.src = this.objectUrl;
        // Forget the length and position of the previous sound: until the new file's metadata is
        // loaded, a stale short length (e.g. the ~50 ms silent probe) made the TV think the song
        // was about to end and preload an auto-fill song right at its start.
        this.state.update(s => ({ ...s, trackId, positionMs: 0, durationMs: 0 }));
      }
      this.audio.currentTime = Math.max(0, positionMs / 1000);
      await this.audio.play();
    } catch (err) {
      if ((err as DOMException)?.name !== 'AbortError') {
        await this.reportFailed(trackId);
      }
    } finally {
      // Give the decoder a moment before fingerprinting continues.
      setTimeout(() => this.recognition.pauseFingerprinting(false), 3000);
    }
  }

  private async resumeFrom(current: ResumeState): Promise<void> {
    await this.play(current.trackId, current.positionMs);
    if (current.paused) {
      this.audio?.pause();
    }
  }

  private fail(): void {
    const trackId = this.state().trackId;
    if (trackId) {
      void this.reportFailed(trackId);
    }
  }

  private async reportFailed(trackId: string): Promise<void> {
    if (!this.partyId) return;
    await lastValueFrom(this.api.playbackFailed(this.partyId, trackId)).catch(() => undefined);
  }

  private sync(): void {
    if (!this.audio) return;
    const a = this.audio;
    this.zone.run(() => this.state.update(s => ({
      ...s,
      positionMs: Math.round((a.currentTime || 0) * 1000),
      durationMs: Number.isFinite(a.duration) ? Math.round(a.duration * 1000) : s.durationMs,
      paused: a.paused,
    })));
  }

  /** Stops playback and releases the file (party ended or page left). */
  stop(): void {
    this.audio?.pause();
    if (this.objectUrl) URL.revokeObjectURL(this.objectUrl);
    this.objectUrl = null;
    this.state.set({ trackId: null, positionMs: 0, durationMs: 0, paused: true });
  }
}
