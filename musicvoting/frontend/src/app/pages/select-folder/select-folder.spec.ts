import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { of } from 'rxjs';
import { SelectFolder } from './select-folder';
import { LocalLibraryApi } from '../../services/local-library';
import { PartyService } from '../../services/party.service';
import { TrackRecognitionService } from '../../services/track-recognition';
import { signal } from '@angular/core';

describe('SelectFolder (local-library spec "Host Chooses a Music Folder During Setup")', () => {
  let api: jasmine.SpyObj<LocalLibraryApi>;
  const progress = signal({ phase: 'done' as const, read: 3, total: 3, fingerprinted: 0, fingerprintTotal: 0, limitReached: false });

  function status(visible: number, acoustidConfigured = true) {
    return { total: 3, visible, unknown: 3 - visible, problems: 0, duplicates: 0, fingerprintPending: 0,
      fingerprinted: 0, acoustidConfigured, maxTracks: 5000, playerReady: false };
  }

  beforeEach(() => {
    api = jasmine.createSpyObj<LocalLibraryApi>('LocalLibraryApi', ['status', 'list']);
    api.list.and.returnValue(of({ tracks: [] }));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: LocalLibraryApi, useValue: api },
        { provide: PartyService, useValue: { currentPartyId: 'p1' } },
        { provide: TrackRecognitionService, useValue: { progress, scan: () => Promise.resolve() } },
      ],
    });
  });

  async function render(visible: number, configured = true) {
    api.status.and.returnValue(of(status(visible, configured)));
    const fixture = TestBed.createComponent(SelectFolder);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture;
  }

  afterEach(() => TestBed.resetTestingModule());

  it('"Weiter" is disabled while no song is visible to guests', async () => {
    const fixture = await render(0);
    const btn: HTMLButtonElement = fixture.nativeElement.querySelector('.continue-btn');
    expect(btn.disabled).toBeTrue();
    fixture.destroy();
  });

  it('"Weiter" is enabled with one visible song and leads to the blocklist', async () => {
    const fixture = await render(1);
    const btn: HTMLButtonElement = fixture.nativeElement.querySelector('.continue-btn');
    expect(btn.disabled).toBeFalse();
    const nav = spyOn(TestBed.inject(Router), 'navigate');
    btn.click();
    expect(nav).toHaveBeenCalledWith(['/select-blocklist']);
    fixture.destroy();
  });

  it('says that files are only read and shows the hints verbatim', async () => {
    progress.set({ ...progress(), limitReached: true });
    const fixture = await render(1, false);
    const text: string = fixture.nativeElement.textContent;
    expect(text).toContain('nichts wird umbenannt oder verändert');
    expect(text).toContain('Nur die ersten 5000 Songs werden verwendet.');
    expect(text).toContain('Erkennung per Fingerabdruck ist nicht eingerichtet.');
    fixture.destroy();
  });
});
