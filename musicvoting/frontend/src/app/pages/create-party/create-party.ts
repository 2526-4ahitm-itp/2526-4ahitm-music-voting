import { Component, ChangeDetectionStrategy } from '@angular/core';
import { Router } from '@angular/router';
import { PartyService } from '../../services/party.service';
import { MvIcon } from '../../shared/mv-icon';
import { MvSpinner } from '../../shared/mv-spinner';
import { MvThemeToggle } from '../../shared/mv-theme-toggle';

@Component({
  selector: 'app-create-party',
  standalone: true,
  imports: [MvIcon, MvSpinner, MvThemeToggle],
  templateUrl: './create-party.html',
  // Shared stage look first, page layout second.
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['../../shared/stage.css', './create-party.css'],
})
/**
 * Creates a party with the chosen music source (host spec "Only Supported Providers Are
 * Selectable"). Spotify hands over to the Spotify login; a local folder party continues with
 * the setup step "Musikordner wählen" (change add-local-folder-provider).
 */
export class CreateParty {
  isLoading = false;
  error: string | null = null;
  /** The selected music source; YouTube cannot be selected yet. */
  provider: 'spotify' | 'local' = 'spotify';

  constructor(private partyService: PartyService, private router: Router) {}

  create() {
    this.isLoading = true;
    this.error = null;
    const provider = this.provider;
    this.partyService.createParty(provider).subscribe({
      next: (res) => {
        if (provider === 'local') {
          this.router.navigate(['/select-folder']);
        } else {
          window.location.href = `/api/party/${res.id}/spotify/login?source=web`;
        }
      },
      error: () => {
        this.isLoading = false;
        this.error = 'Party konnte nicht erstellt werden. Bitte versuche es erneut.';
      }
    });
  }

  goBack() {
    this.router.navigate(['/host-options']);
  }
}
