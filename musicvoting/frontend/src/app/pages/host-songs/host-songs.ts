import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { PartyService } from '../../services/party.service';
import { MvHostMenu } from '../../shared/mv-host-menu';
import { MvLocalSongList } from '../../shared/mv-local-song-list';
import { MvThemeToggle } from '../../shared/mv-theme-toggle';

/**
 * "Songs bearbeiten" in the host menu of a local folder party: the host corrects artist,
 * title and album on the phone while the party runs (local-library spec "Host Corrects Song
 * Details for the Party"). The list itself is the shared song list of the setup page.
 */
@Component({
  selector: 'app-host-songs',
  standalone: true,
  imports: [MvHostMenu, MvLocalSongList, MvThemeToggle],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['../../shared/stage.css'],
  template: `
    <div class="host-stage">
      <header class="host-top">
        <mv-host-menu active="songs" />
        <span class="host-title">MusicVoting</span>
        <mv-theme-toggle />
      </header>
      <main class="host-content">
        <div class="stage-column">
          <h1 class="stage-heading">Songs bearbeiten</h1>
          <p class="stage-lead">Korrigiere Künstler und Titel. Unbekannte Songs sehen Gäste erst, wenn sie einen Namen haben.</p>
          @if (partyId) {
            <mv-local-song-list [partyId]="partyId" />
          }
        </div>
      </main>
    </div>
  `,
})
export class HostSongs {
  readonly partyId = inject(PartyService).currentPartyId;
}
