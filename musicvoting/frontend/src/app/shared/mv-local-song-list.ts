import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal, computed } from '@angular/core';
import { lastValueFrom } from 'rxjs';
import { HostLocalTrack, LocalLibraryApi, STATUS_REASON } from '../services/local-library';
import { MvCover } from './mv-cover';
import { MvIcon } from './mv-icon';

type Filter = 'all' | 'unknown' | 'problems';

/**
 * The host's list of the songs in the music folder, with the reason a song is hidden from
 * guests and inline correction of artist, title and album (local-library spec "Host Corrects
 * Song Details for the Party"). Used on the setup page "Musikordner wählen" and in the host
 * dashboard; a correction applies only to this party.
 */
@Component({
  selector: 'mv-local-song-list',
  standalone: true,
  imports: [MvCover, MvIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['./stage.css'],
  styles: `
    .filters { display: flex; flex-wrap: wrap; gap: 8px; margin: 0; padding: 0; border: 0; }
    .filters legend { position: absolute; width: 1px; height: 1px; overflow: hidden; clip: rect(0 0 0 0); }
    .filter { min-height: 44px; padding: 0 16px; border-radius: 999px; border: 1px solid var(--mv-stage-tint-3);
      background: transparent; color: var(--mv-on-stage); font: inherit; cursor: pointer; }
    .filter[aria-pressed='true'] { background: var(--mv-stage-tint-strong); border-color: var(--mv-on-stage); font-weight: 700; }
    .song { display: grid; grid-template-columns: auto 1fr auto; gap: 12px; align-items: center; }
    .reason { font-size: .875rem; color: var(--mv-on-stage-muted); }
    .reason.warn { color: var(--mv-on-stage); font-weight: 700; }
    .file { font-size: .8rem; color: var(--mv-on-stage-muted); overflow-wrap: anywhere; }
    .edit-btn { min-width: 44px; min-height: 44px; }
    form.edit { display: grid; gap: 10px; padding: 12px 0 16px; }
    form.edit label { display: grid; gap: 4px; font-size: .9rem; }
    .edit-actions { display: flex; gap: 8px; flex-wrap: wrap; }
    .count { color: var(--mv-on-stage-muted); font-size: .9rem; }
  `,
  template: `
    <fieldset class="filters">
      <legend>Songs filtern</legend>
      <button type="button" class="filter" [attr.aria-pressed]="filter() === 'all'" (click)="filter.set('all')">Alle</button>
      <button type="button" class="filter" [attr.aria-pressed]="filter() === 'unknown'" (click)="filter.set('unknown')">Unbekannt</button>
      <button type="button" class="filter" [attr.aria-pressed]="filter() === 'problems'" (click)="filter.set('problems')">Probleme</button>
    </fieldset>
    <p class="count" aria-live="polite">{{ shown().length }} von {{ tracks().length }} Songs</p>

    <div role="alert">
      @if (error()) {
        <p class="host-status error">{{ error() }}</p>
      }
    </div>

    <ul class="host-list">
      @for (t of shown(); track t.id) {
        <li>
          <div class="host-row song">
            <mv-cover class="host-row-cover" [url]="t.coverUrl" />
            <span class="host-row-text">
              <span class="host-row-title">{{ t.title || 'Unbekannter Titel' }}</span>
              <span class="host-row-artist">{{ t.artist || 'Unbekannter Künstler' }}</span>
              @if (reason(t); as r) {
                <span class="reason warn">{{ r }}</span>
              }
              <span class="file">{{ fileName(t) }}</span>
            </span>
            <button type="button" class="host-icon-btn edit-btn" [attr.aria-label]="'Song bearbeiten: ' + fileName(t)"
                    [attr.aria-expanded]="editing() === t.id" (click)="startEdit(t)">
              <mv-icon name="pencil" [size]="20" />
            </button>
          </div>
          @if (editing() === t.id) {
            <form class="edit" (submit)="save($event, t)">
              <label>Künstler
                <input class="stage-input" name="artist" [value]="t.artist ?? ''" required autocomplete="off" />
              </label>
              <label>Titel
                <input class="stage-input" name="title" [value]="t.title ?? ''" required autocomplete="off" />
              </label>
              <label>Album (optional)
                <input class="stage-input" name="album" [value]="t.album ?? ''" autocomplete="off" />
              </label>
              <div class="edit-actions">
                <button class="host-btn primary" type="submit" [disabled]="saving()">Speichern</button>
                <button class="host-btn" type="button" (click)="editing.set(null)">Abbrechen</button>
              </div>
            </form>
          }
        </li>
      } @empty {
        <li class="host-empty"><p>Keine Songs in dieser Ansicht.</p></li>
      }
    </ul>
  `,
})
export class MvLocalSongList implements OnInit {
  readonly partyId = input.required<string>();
  /** Start filter, e.g. "unknown" when opened from the "unbekannt" counter. */
  readonly initialFilter = input<Filter>('all');

  private api = inject(LocalLibraryApi);

  readonly tracks = signal<HostLocalTrack[]>([]);
  readonly filter = signal<Filter>('all');
  readonly editing = signal<string | null>(null);
  readonly saving = signal(false);
  readonly error = signal<string | null>(null);

  readonly shown = computed(() => {
    const f = this.filter();
    return this.tracks().filter(t =>
      f === 'all' ? true : f === 'unknown' ? t.status === 'UNKNOWN' : t.status !== 'OK' && t.status !== 'UNKNOWN');
  });

  ngOnInit(): void {
    this.filter.set(this.initialFilter());
    void this.reload();
  }

  /** Reloads the list, e.g. after a `local-catalog-updated` event. */
  async reload(): Promise<void> {
    try {
      const res = await lastValueFrom(this.api.list(this.partyId()));
      this.tracks.set(res.tracks);
    } catch {
      this.error.set('Songs konnten nicht geladen werden.');
    }
  }

  /** The host's wording for why a song is hidden, or null if guests see it. */
  reason(t: HostLocalTrack): string | null {
    return STATUS_REASON[t.status];
  }

  /** File name without folders, taken from the `fileKey` ("path|size"). */
  fileName(t: HostLocalTrack): string {
    const path = t.fileKey.slice(0, t.fileKey.lastIndexOf('|'));
    return path.slice(path.lastIndexOf('/') + 1);
  }

  /** Opens the edit form of a song, or closes it when it is already open. */
  startEdit(t: HostLocalTrack): void {
    this.error.set(null);
    this.editing.set(this.editing() === t.id ? null : t.id);
  }

  /** Saves the host's correction; artist and title are required, album is optional. */
  async save(event: Event, t: HostLocalTrack): Promise<void> {
    event.preventDefault();
    const form = event.target as HTMLFormElement;
    const data = new FormData(form);
    const values = {
      artist: String(data.get('artist') ?? '').trim(),
      title: String(data.get('title') ?? '').trim(),
      album: String(data.get('album') ?? '').trim(),
    };
    if (!values.artist || !values.title) {
      this.error.set('Bitte Künstler und Titel ausfüllen.');
      return;
    }
    this.saving.set(true);
    try {
      const updated = await lastValueFrom(this.api.correct(this.partyId(), t.id, values));
      this.tracks.update(list => list.map(x => (x.id === updated.id ? updated : x)));
      this.editing.set(null);
      this.error.set(null);
    } catch {
      this.error.set('Speichern hat nicht geklappt. Bitte versuche es erneut.');
    } finally {
      this.saving.set(false);
    }
  }
}
