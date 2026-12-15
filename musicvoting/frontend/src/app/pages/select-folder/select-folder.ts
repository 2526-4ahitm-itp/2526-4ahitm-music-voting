import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { lastValueFrom } from 'rxjs';
import { PartyService } from '../../services/party.service';
import { FolderAccessService, MAX_LOCAL_TRACKS } from '../../services/folder-access';
import { LibraryStatus, LocalLibraryApi } from '../../services/local-library';
import { TrackRecognitionService } from '../../services/track-recognition';
import { MvIcon } from '../../shared/mv-icon';
import { MvSpinner } from '../../shared/mv-spinner';
import { MvThemeToggle } from '../../shared/mv-theme-toggle';
import { MvLocalSongList } from '../../shared/mv-local-song-list';

/** How often the counters refresh while recognition runs. */
const STATUS_POLL_MS = 3000;

/**
 * Setup step "Musikordner wählen" of a local folder party (local-library spec "Host Chooses a
 * Music Folder During Setup", design D15): the host picks the folder on the TV laptop, the
 * songs are read and recognised, and "Weiter" leads to the blocklist as soon as one song is
 * visible to guests. Recognition keeps running in the background after the host moves on.
 */
@Component({
  selector: 'app-select-folder',
  standalone: true,
  imports: [MvIcon, MvSpinner, MvThemeToggle, MvLocalSongList],
  templateUrl: './select-folder.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['../../shared/stage.css', './select-folder.css'],
})
export class SelectFolder implements OnInit, OnDestroy {
  private partyService = inject(PartyService);
  private folderAccess = inject(FolderAccessService);
  private api = inject(LocalLibraryApi);
  private recognition = inject(TrackRecognitionService);
  private router = inject(Router);

  readonly maxTracks = MAX_LOCAL_TRACKS;
  readonly progress = this.recognition.progress;
  readonly status = signal<LibraryStatus | null>(null);
  readonly picking = signal(false);
  readonly error = signal<string | null>(null);
  readonly showSongs = signal(false);

  readonly canContinue = computed(() => (this.status()?.visible ?? 0) > 0);
  readonly hasFolder = computed(() => this.progress().phase !== 'idle' || (this.status()?.total ?? 0) > 0);
  readonly limitReached = computed(() => this.progress().limitReached);
  /** Songs without a name are still being looked up; without an API key nothing is. */
  readonly recognitionRunning = computed(() => !this.noFingerprint() && (this.status()?.fingerprintPending ?? 0) > 0);
  readonly noFingerprint = computed(() => this.status() !== null && this.status()!.acoustidConfigured === false);

  partyId: string | null = null;
  private poll: ReturnType<typeof setInterval> | null = null;

  ngOnInit(): void {
    this.partyId = this.partyService.currentPartyId;
    void this.refreshStatus();
    this.poll = setInterval(() => void this.refreshStatus(), STATUS_POLL_MS);
  }

  ngOnDestroy(): void {
    if (this.poll) clearInterval(this.poll);
  }

  /** Opens the folder dialog (inside the click, as browsers require) and starts reading. */
  async chooseFolder(): Promise<void> {
    if (!this.partyId) return;
    this.error.set(null);
    this.picking.set(true);
    try {
      const content = await this.folderAccess.pickFolder(this.partyId);
      if (content.files.length === 0) {
        this.error.set('In diesem Ordner sind keine Musikdateien.');
        return;
      }
      // The scan continues in the background; the counters follow via polling.
      void this.recognition.scan(this.partyId, content.files, content.totalAudioFiles)
        .then(() => this.refreshStatus())
        .catch(() => this.error.set('Der Ordner konnte nicht vollständig gelesen werden. Bitte wähle ihn erneut.'));
    } catch (err) {
      if ((err as DOMException)?.name !== 'AbortError') {
        this.error.set('Der Ordner konnte nicht geöffnet werden. Bitte versuche es erneut.');
      }
    } finally {
      this.picking.set(false);
    }
  }

  continue(): void {
    if (!this.canContinue()) return;
    this.router.navigate(['/select-blocklist']);
  }

  /** Polled while the page is open, for the scan counters it shows. */
  async refreshStatus(): Promise<void> {
    if (!this.partyId) return;
    try {
      this.status.set(await lastValueFrom(this.api.status(this.partyId)));
    } catch {
      // Keep the last counters; the next poll tries again.
    }
  }
}
