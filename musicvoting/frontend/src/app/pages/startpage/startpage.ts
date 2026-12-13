import { Component, OnInit, OnDestroy, NgZone, ChangeDetectorRef, ElementRef, Optional, ChangeDetectionStrategy, Injector, effect } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ActivatedRoute, Router } from '@angular/router';
import { SpotifyWebPlayerService } from '../../services/spotify-player';
import { HttpClient } from '@angular/common/http';
import { lastValueFrom } from 'rxjs';
import { Subscription } from 'rxjs';
import { PartyService } from '../../services/party.service';
import { MvCover } from '../../shared/mv-cover';
import { MvIcon } from '../../shared/mv-icon';
import { MvCreditFooter } from '../../shared/mv-credit-footer';
import { LocalPlayerService, LocalPlaybackState } from '../../services/local-player';
import { FolderAccessService } from '../../services/folder-access';
import { TrackRecognitionService } from '../../services/track-recognition';

/**
 * What the TV of a local folder party still needs before music can play (design D6, D12):
 * 'choose' – pick the folder again (Firefox/Safari after a reload), 'allow' – confirm the
 * remembered folder (Chrome/Edge), 'start' – one click to unlock audio, 'none' – playing.
 */
export type LocalStep = 'choose' | 'allow' | 'start' | 'none';

/** How many queue entries the TV shows; the rest is summarised as "+ N weitere". */
export const TV_QUEUE_LIMIT = 5;

/**
 * The TV page ("Player"): plays the music of the party and shows the current song, the queue
 * and the QR code. Spotify parties play through the Web Playback SDK, local folder parties
 * through {@link LocalPlayerService}. It advances the queue when a song ends and asks for the
 * auto-refill shortly before that.
 */
@Component({
  selector: 'app-startpage',
  standalone: true,
  imports: [CommonModule, MvCover, MvIcon, MvCreditFooter],
  templateUrl: './startpage.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./startpage.css'],
})
export class Startpage implements OnInit, OnDestroy {
  tracks: any[] = [];

  /**
   * Queue entries whose like count just changed; their heart and number pulse once
   * (dashboard spec "Dashboard Pulses When a Like Count Changes"), so a new like is
   * noticeable from the couch. Keyed by URI, cleared after PULSE_MS.
   */
  readonly pulsing = new Set<string>();
  static readonly PULSE_MS = 600;
  /** Like count per URI from the previous queue snapshot, to see what changed. */
  private lastLikes = new Map<string, number>();
  private pulseTimers = new Map<string, ReturnType<typeof setTimeout>>();
  menuOpen = false;
  currentTrack: any = null;
  private eventSource?: EventSource;

  // Per-track end detection. The Spotify SDK reports `paused && position === 0`
  // both when a track *ends* and briefly while the next track is *loading*. A single
  // shared flag gets confused when the queue source switches rapidly between
  // guest-added and auto-filled songs and can swallow a real end → playback stalls.
  // Instead we key the detection to the playing track's URI: only treat paused/0 as
  // an end after we've actually seen that URI play, and handle each URI's end once.
  private playingUri: string | null = null;
  private sawPlaybackForUri = false;
  private endHandledForUri = false;

  currentPosition = 0;
  currentDuration = 0;
  progressPercent = 0;
  progressInterval: any;
  private queueUpdatesSub?: Subscription;

  private partyId: string | null = null;
  private isAdvancing = false;
  private preparedNextForUri: string | null = null;
  private readonly PREPARE_NEXT_LEAD_MS = 3000;
  pin: string | null = null;
  qrUrl: string | null = null;

  /** True for a local folder party: audio comes from the folder, not from Spotify. */
  isLocal = false;
  localStep: LocalStep = 'none';
  localBusy = false;
  localError: string | null = null;

  constructor(
    private spotifyService: SpotifyWebPlayerService,
    private ngZone: NgZone,
    private http: HttpClient,
    private cd: ChangeDetectorRef,
    private partyService: PartyService,
    private route: ActivatedRoute,
    private router: Router,
    // Optional so the existing unit tests can construct the class without a DOM host.
    @Optional() private host?: ElementRef<HTMLElement>,
    // Local folder parties (change add-local-folder-provider); optional so unit tests can
    // construct the page without them.
    @Optional() private localPlayer?: LocalPlayerService,
    @Optional() private folderAccess?: FolderAccessService,
    @Optional() private recognition?: TrackRecognitionService,
    @Optional() private injector?: Injector,
  ) {}

  /** SDK reported an account error (no Premium); read as a signal so zoneless CD re-renders. */
  get playerAccountError(): boolean {
    return this.spotifyService.accountError();
  }

  /** The top entries shown on the TV (dashboard spec: top 5). */
  get visibleTracks(): any[] {
    return this.tracks.slice(0, TV_QUEUE_LIMIT);
  }

  /** Number of waiting songs that do not fit on the screen. */
  get moreCount(): number {
    return Math.max(0, this.tracks.length - TV_QUEUE_LIMIT);
  }

  async ngOnInit() {
    const partyIdFromUrl = this.route.snapshot.queryParamMap.get('partyId');
    if (partyIdFromUrl) {
      this.partyService.setCurrentPartyId(partyIdFromUrl);
    }

    this.partyId = this.partyService.currentPartyId;
    this.pin = this.partyService.currentPin;
    if (this.partyId) {
      this.qrUrl = `/api/party/${this.partyId}/qr`;
      try {
        const party = await lastValueFrom(this.partyService.getParty(this.partyId));
        this.pin = party.pin;
        this.isLocal = party.provider === 'local';
      } catch {
        if (!this.pin) {
          this.pin = 'nicht verfügbar';
        }
      }
    }
    this.startLoginEventStream();

    if (this.isLocal && this.partyId) {
      await this.initLocalPlayer(this.partyId);
      return;
    }

    if (this.partyId) {
      try {
        const res: any = await lastValueFrom(
          this.http.get(`/api/party/${this.partyId}/track/current`)
        );
        const hasTrack = !!res?.track;
        if (hasTrack) {
          this.currentTrack = res.track;
        }
        await this.spotifyService.initPlayer(true);
      } catch {
        await this.spotifyService.initPlayer(true);
      }
    } else {
      await this.spotifyService.initPlayer(true);
    }

    this.loadPlaylist();

    this.spotifyService.getPlayerStatus().subscribe(state => {
      if (!state) return;

      this.ngZone.run(() => {
        this.currentPosition = state.position || 0;
        this.currentDuration = state.duration || 0;
        this.updateProgressPercent();
        this.publishProgress(!!state.paused);

        if (!state.paused) {
          this.startProgressTimer();
        } else {
          this.stopProgressTimer();
        }

        this.maybeAdvanceOnEnd(state);

        this.cd.detectChanges();
      });
    });

    this.queueUpdatesSub = this.spotifyService.getQueueUpdates().subscribe(() => {
      this.loadPlaylist();
      this.ensurePlaybackIfIdle();
    });
  }

  /**
   * Decides whether the current track has ended and autoplay should advance.
   *
   * The decision is keyed to the playing track's URI so it survives rapid
   * transitions between guest-added and auto-filled songs:
   * - a new URI resets the per-track state (and is not yet considered "playing");
   * - any non-paused / position > 0 state confirms that URI is genuinely playing;
   * - a paused, ended state is only acted on once we've seen the URI play, and each
   *   URI's end fires `playNext` exactly once.
   *
   * Called from BOTH the `player_state_changed` event and the 1-second progress poll,
   * so autoplay still advances even if the SDK drops the end event after several rapid
   * track changes (a known cause of "the next song shows but doesn't play"). The
   * per-URI guard makes the two paths idempotent.
   */
  private maybeAdvanceOnEnd(state: any) {
    if (!state) return;
    const uri = state?.track_window?.current_track?.uri ?? null;
    if (uri && uri !== this.playingUri) {
      this.playingUri = uri;
      this.sawPlaybackForUri = false;
      this.endHandledForUri = false;
    }

    if (!state.paused || state.position > 0) {
      this.sawPlaybackForUri = true;
    }

    const duration = state.duration || 0;
    const position = state.position || 0;

    // Advance when the track has ended — paused at position 0 (the SDK resets to 0) or paused
    // right at its duration (the SDK occasionally leaves it there). A mid-song manual pause sits
    // well inside the track, so it is not mistaken for an end. Advancing only at the natural end
    // (not early) keeps the displayed song in sync with the audio.
    const ended = state.paused
      && (position === 0 || (duration > 0 && position >= duration - 2000));

    if (this.sawPlaybackForUri && !this.endHandledForUri && ended) {
      this.endHandledForUri = true;
      this.playNext();
    }
  }

  /**
   * Third, SDK-event-independent end-detection path: once the elapsed position reaches
   * the current track's duration, the song is over — advance.
   *
   * This is the safety net for the worst case behind "the next song shows but stays
   * paused": the Spotify SDK can fail to emit the `player_state_changed` end event AND
   * `getCurrentState()` returns `null` the moment the web player stops being the active
   * device — so both other paths go blind exactly at the end of a track. Elapsed time
   * still gets there (the progress timer interpolates when the SDK is silent). Keyed per
   * URI via `endHandledForUri`, so it advances at most once per track.
   */
  private maybeAdvanceOnElapsed() {
    if (!this.playingUri || !this.sawPlaybackForUri || this.endHandledForUri) return;
    const duration = this.currentDuration || this.currentTrack?.duration_ms || 0;
    if (duration > 0 && this.currentPosition >= duration) {
      this.endHandledForUri = true;
      this.playNext();
    }
  }

  /**
   * Spotify: reads the real position from the SDK once per second, updates the progress bar and
   * relays it to the dashboard. Stops itself while paused.
   */
  startProgressTimer() {
    if (this.progressInterval) return;
    this.progressInterval = setInterval(async () => {
      // Echte Position aus dem SDK lesen, statt lokal hochzuzählen (verhindert Drift).
      const state = await this.spotifyService.getCurrentState();
      this.ngZone.run(() => {
        let paused = false;
        if (state) {
          this.currentPosition = state.position || 0;
          this.currentDuration = state.duration || this.currentDuration;
          paused = !!state.paused;
          if (paused) {
            this.stopProgressTimer();
          }
        } else {
          // Fallback: SDK liefert keinen Zustand -> lokal interpolieren.
          this.currentPosition += 1000;
        }
        this.updateProgressPercent();
        this.maybePrepareNext(state, paused);
        // Second end-detection path: if the SDK dropped the player_state_changed
        // event at the track end, this poll still catches the ended state and advances.
        this.maybeAdvanceOnEnd(state);
        // Third path: elapsed time reached the duration (covers a null SDK state).
        this.maybeAdvanceOnElapsed();
        this.publishProgress(paused);
        this.cd.detectChanges();
      });
    }, 1000);
  }

  /**
   * ~3 seconds before the current song ends, ask the backend to preload one playlist song (only
   * if the queue is empty) so autoplay continues without a load gap. Fires once per track, so the
   * "up next" list stays empty during most of the song — long enough for guests to add their own
   * songs, which then take precedence over the auto-fill.
   */
  private maybePrepareNext(state: any, paused: boolean) {
    if (paused || !this.partyId) return;
    const uri = state?.track_window?.current_track?.uri ?? this.currentTrack?.uri;
    const duration = state?.duration ?? this.currentDuration;
    const position = state?.position ?? this.currentPosition;
    if (!uri || !duration || duration <= 0) return;
    const remaining = duration - position;
    if (remaining > 0 && remaining <= this.PREPARE_NEXT_LEAD_MS && this.preparedNextForUri !== uri) {
      this.preparedNextForUri = uri;
      this.http.post(`/api/party/${this.partyId}/track/prepare-next`, {})
        .subscribe({ error: () => { /* best-effort preload */ } });
    }
  }

  stopProgressTimer() {
    if (this.progressInterval) {
      clearInterval(this.progressInterval);
      this.progressInterval = null;
    }
  }

  updateProgressPercent() {
    // SDK-Dauer bevorzugen; auf Queue-Metadaten zurückfallen, falls noch kein SDK-Zustand vorliegt.
    const duration = this.currentDuration || this.currentTrack?.duration_ms || 0;
    if (duration > 0) {
      this.progressPercent = Math.min((this.currentPosition / duration) * 100, 100);
    }
  }

  /**
   * Broadcasts the current playback position over the existing SSE bus (via a
   * lightweight POST) so the host dashboard can mirror this progress bar.
   */
  private publishProgress(paused: boolean) {
    if (!this.partyId) return;
    this.http.post(`/api/party/${this.partyId}/track/progress`, {
      position: this.currentPosition,
      duration: this.currentDuration,
      paused,
    }).subscribe({ error: () => { /* progress is best-effort */ } });
  }

  formatTime(ms: number): string {
    if (!ms || isNaN(ms)) return '0:00';
    const totalSeconds = Math.floor(ms / 1000);
    const minutes = Math.floor(totalSeconds / 60);
    const seconds = totalSeconds % 60;
    return `${minutes}:${seconds.toString().padStart(2, '0')}`;
  }

  /** Loads the song the backend considers current. */
  async loadCurrentTrack() {
    if (!this.partyId) return;
    try {
      const res: any = await lastValueFrom(
        this.http.get(`/api/party/${this.partyId}/track/current`)
      );
      this.ngZone.run(() => {
        this.currentTrack = res?.track ?? null;
        this.cd.detectChanges();
      });
    } catch (err) {
      console.error('Fehler beim Laden des aktuellen Songs:', err);
    }
  }

  /**
   * Advances to the next song. `isAdvancing` stays set for 3 s after a success, because the
   * SDK reports several end states for one song end and each would otherwise skip a song
   * (playback spec).
   */
  async playNext() {
    if (!this.partyId || this.isAdvancing) return;
    this.isAdvancing = true;
    try {
      const response: any = await lastValueFrom(this.http.post(`/api/party/${this.partyId}/track/next`, {}));
      if (response && response.status === 'empty') {
        console.warn('playNext: queue is empty');
      }
      await this.loadCurrentTrack();
      this.loadPlaylist();
    } catch (err) {
      console.error('Fehler beim Weiterschalten:', err);
      // Reset flag on error so next song can be attempted
      this.isAdvancing = false;
    } finally {
      if (this.isAdvancing) {
        setTimeout(() => { this.isAdvancing = false; }, 3000);
      }
    }
  }

  /**
   * Starts playback when a song is added to an *idle* party.
   *
   * Autoplay otherwise only advances on a track-end transition, which never comes
   * when nothing is playing — so after the queue drains and playback stops, a freshly
   * added song would just sit there paused until someone presses play. This bridges
   * that gap, but ONLY when the backend reports no active track: a song that is
   * currently playing (or intentionally paused by the host) stays untouched, so this
   * never hijacks normal playback or a deliberate pause.
   */
  private async ensurePlaybackIfIdle() {
    if (!this.partyId || this.isAdvancing) return;
    try {
      const current: any = await lastValueFrom(
        this.http.get(`/api/party/${this.partyId}/track/current`)
      );
      if (current?.track) return; // something is already current — don't interfere

      const queueRes: any = await lastValueFrom(this.spotifyService.getQueue());
      const waiting = Array.isArray(queueRes?.queue)
        ? queueRes.queue.filter((t: any) => !t?.isCurrentlyPlaying)
        : [];
      if (waiting.length === 0) return;

      // With nothing playing, advancing starts the first queued song.
      await this.playNext();
    } catch {
      // best-effort — a failed probe must not break anything
    }
  }

  /** Reloads the queue below the current song and animates rows that moved or got new likes. */
  async loadPlaylist() {
    if (!this.partyId) return;
    try {
      const res: any = await lastValueFrom(this.spotifyService.getQueue());
      this.ngZone.run(() => {
        if (Array.isArray(res.queue)) {
          const currentUri = this.currentTrack?.uri;
          const currentId = this.currentTrack?.id;
          const before = this.measureRows();
          this.tracks = res.queue.filter((track: any) => {
            if (track?.isCurrentlyPlaying) return false;
            if (currentUri && track?.uri === currentUri) return false;
            if (currentId && track?.id === currentId) return false;
            return true;
          });
          this.markLikeChanges();
          this.cd.detectChanges();
          this.animateRows(before);
          // Reset prepareNext flag when queue changes so autoplay can trigger again
          this.preparedNextForUri = null;
        }
      });
    } catch (err) {
      console.error('Fehler beim Laden der Playlist:', err);
    }
  }

  /**
   * Starts the pulse for every visible entry whose like count differs from the last
   * snapshot. The first snapshot and newly added songs do not pulse: they fade in
   * already, and a pulse there would not mean "someone just liked this".
   * A change during a running pulse extends it instead of stacking a second one.
   */
  private markLikeChanges() {
    const visible = new Set(this.visibleTracks.map((t: any) => t?.uri));
    for (const track of this.tracks) {
      const uri = track?.uri;
      if (!uri) continue;
      const likes = track.likeCount ?? 0;
      const before = this.lastLikes.get(uri);
      if (before !== undefined && before !== likes && visible.has(uri)) {
        this.pulse(uri);
      }
    }
    this.lastLikes = new Map(this.tracks.filter((t: any) => t?.uri).map((t: any) => [t.uri, t.likeCount ?? 0]));
  }

  private pulse(uri: string) {
    const running = this.pulseTimers.get(uri);
    if (running) clearTimeout(running);
    this.pulsing.add(uri);
    this.pulseTimers.set(uri, setTimeout(() => {
      this.pulseTimers.delete(uri);
      this.pulsing.delete(uri);
      this.cd.detectChanges();
    }, Startpage.PULSE_MS));
  }

  /**
   * FLIP step 1: remember where each visible queue row is before the data
   * changes. Rows are keyed by their track id (data-flip-id).
   */
  private measureRows(): Map<string, DOMRect> {
    const rects = new Map<string, DOMRect>();
    const root = this.host?.nativeElement;
    if (!root?.querySelectorAll) return rects;
    root.querySelectorAll<HTMLElement>('[data-flip-id]').forEach((el) => {
      rects.set(el.dataset['flipId']!, el.getBoundingClientRect());
    });
    return rects;
  }

  /**
   * FLIP step 2: after re-rendering, move each row from its old position to
   * the new one so rank changes are visible from across the room instead of
   * jumping (dashboard spec "Dashboard Animates Rank Changes"). New rows fade
   * in. Skipped entirely under prefers-reduced-motion and in environments
   * without the Web Animations API.
   */
  private animateRows(before: Map<string, DOMRect>): void {
    const root = this.host?.nativeElement;
    if (!root?.querySelectorAll || typeof window === 'undefined') return;
    if (window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return;

    root.querySelectorAll<HTMLElement>('[data-flip-id]').forEach((el) => {
      if (typeof el.animate !== 'function') return;
      const old = before.get(el.dataset['flipId']!);
      const now = el.getBoundingClientRect();
      const easing = 'cubic-bezier(0.16, 1, 0.3, 1)';
      if (!old) {
        el.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 300, easing });
      } else if (Math.abs(old.top - now.top) > 1) {
        el.animate(
          [{ transform: `translateY(${old.top - now.top}px)` }, { transform: 'none' }],
          { duration: 400, easing },
        );
      }
    });
  }

  trackById(index: number, track: any) {
    return track.id || track.uri || index;
  }

  toggleMenu() {
    this.menuOpen = !this.menuOpen;
  }

  ngOnDestroy() {
    this.pulseTimers.forEach((t) => clearTimeout(t));
    this.pulseTimers.clear();
    this.stopProgressTimer();
    this.queueUpdatesSub?.unsubscribe();
    this.eventSource?.close();
    if (this.isLocal) {
      this.localPlayer?.stop();
    } else {
      this.spotifyService.disconnectPlayer();
    }
  }

  // --- local folder parties (change add-local-folder-provider) ---

  /**
   * Sets up the folder player: finds out which click the TV still needs (choose the folder
   * again, allow the remembered folder, or just start) and mirrors the audio element's state
   * into the progress bar like the Spotify path does.
   */
  private async initLocalPlayer(partyId: string): Promise<void> {
    if (!this.localPlayer || !this.folderAccess) return;
    this.localPlayer.attach(partyId);
    this.localPlayer.onEnded = () => this.playNext();
    if (this.folderAccess.hasFolder()) {
      // Opened from the setup in this tab: the folder is in memory and the tab was clicked in,
      // so the TV usually becomes ready by itself and the host starts with Play on the
      // dashboard. Only if the browser blocks sound, the "Party starten" button appears.
      this.localStep = (await this.localPlayer.unlock()) ? 'none' : 'start';
    } else {
      const remembered = await this.folderAccess.rememberedFolderState(partyId);
      this.localStep = remembered === 'none' ? 'choose' : 'allow';
    }
    try {
      const res: any = await lastValueFrom(this.http.get(`/api/party/${partyId}/track/current`));
      this.currentTrack = res?.track ?? null;
    } catch { /* shown as soon as the next event arrives */ }
    const player = this.localPlayer;
    effect(() => this.onLocalState(player.state()), { injector: this.injector });
    this.loadPlaylist();
    this.queueUpdatesSub = this.spotifyService.getQueueUpdates().subscribe(() => {
      this.loadPlaylist();
      this.ensurePlaybackIfIdle();
    });
    this.cd.detectChanges();
  }

  /**
   * The click on the TV, only shown when it is really needed (design D12): after a reload the
   * folder must be reattached (without a new scan, design D6), or the browser blocked sound.
   * It unlocks audio and tells the backend the TV is ready.
   */
  async startLocal(): Promise<void> {
    if (!this.partyId || this.localBusy || !this.localPlayer || !this.folderAccess) return;
    this.localBusy = true;
    this.localError = null;
    try {
      let content = null;
      if (this.localStep === 'choose') {
        content = await this.folderAccess.pickFolder(this.partyId);
      } else if (this.localStep === 'allow') {
        content = await this.folderAccess.reopenRememberedFolder(this.partyId);
        if (!content) {
          this.localStep = 'choose';
          this.localError = 'Kein Zugriff auf den Ordner. Bitte wähle ihn erneut.';
          return;
        }
      }
      if (content) {
        void this.recognition?.reattach(this.partyId, content.files, content.totalAudioFiles).catch(() => undefined);
        // The ids must be known before the first song plays; reattach registers them first.
        await this.waitForIds();
      }
      if (!(await this.localPlayer.unlock())) {
        this.localStep = 'start';
        this.localError = 'Der Browser hat die Wiedergabe blockiert. Klick noch einmal auf „Party starten“.';
        return;
      }
      this.localStep = 'none';
      await this.ensurePlaybackIfIdle();
    } catch (err) {
      if ((err as DOMException)?.name !== 'AbortError') {
        this.localError = 'Der Ordner konnte nicht geöffnet werden. Bitte versuche es erneut.';
      }
    } finally {
      this.localBusy = false;
      this.cd.detectChanges();
    }
  }

  /** Short wait until the reattach answer mapped the track ids to files. */
  private async waitForIds(): Promise<void> {
    const trackId = this.currentTrack?.uri?.startsWith('local:') ? this.currentTrack.uri.slice(6) : null;
    for (let i = 0; i < 20; i++) {
      if (!trackId || this.folderAccess?.fileForTrack(trackId)) return;
      await new Promise(r => setTimeout(r, 250));
    }
  }

  /** Same bookkeeping as the Spotify state handler: progress bar, relay, preload of the next song. */
  private onLocalState(state: LocalPlaybackState): void {
    if (!this.isLocal || !state.trackId) return;
    this.currentPosition = state.positionMs;
    this.currentDuration = state.durationMs || this.currentTrack?.duration_ms || 0;
    this.updateProgressPercent();
    this.publishProgress(state.paused);
    this.maybePrepareNext({ duration: this.currentDuration, position: this.currentPosition,
      track_window: { current_track: { uri: `local:${state.trackId}` } } }, state.paused);
    this.cd.detectChanges();
  }

  private startLoginEventStream() {
    this.eventSource?.close();
    const partyQuery = this.partyId ? `&partyId=${encodeURIComponent(this.partyId)}` : '';
    this.eventSource = new EventSource(`/api/spotify/events?source=web${partyQuery}`);
    this.eventSource.onmessage = (event) => {
      try {
        const data = JSON.parse(event.data);
        if (this.isLocal && this.localPlayer?.handleEvent(data?.type, data?.payload ?? {})) {
          return;
        }
        if (data?.type === 'login-success') {
          window.location.reload();
        } else if (data?.type === 'queue-updated' || data?.type === 'vote-updated') {
          this.loadPlaylist();
          this.ensurePlaybackIfIdle();
        } else if (data?.type === 'track-changed') {
          this.loadCurrentTrack();
          this.loadPlaylist();
        } else if (data?.type === 'party-ended' && this.isLocal) {
          this.localPlayer?.stop();
          this.ngZone.run(() => this.router.navigate(['/']));
        } else if (data?.type === 'party-ended') {
          this.spotifyService.disconnectPlayer().then(() => {
            this.ngZone.run(() => this.router.navigate(['/']));
          });
        }
      } catch {
        // ignore malformed events
      }
    };
  }
}
