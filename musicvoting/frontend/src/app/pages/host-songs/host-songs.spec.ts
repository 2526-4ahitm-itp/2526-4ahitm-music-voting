import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { BehaviorSubject, of } from 'rxjs';
import { HostSongs } from './host-songs';
import { PartyService } from '../../services/party.service';
import { LocalLibraryApi } from '../../services/local-library';

/** "Songs bearbeiten" (local-library spec "Host Corrects Song Details for the Party"). */
describe('HostSongs', () => {
  let api: jasmine.SpyObj<LocalLibraryApi>;

  async function render(partyId: string | null) {
    api = jasmine.createSpyObj<LocalLibraryApi>('LocalLibraryApi', ['list']);
    api.list.and.returnValue(of({ tracks: [
      { id: 't1', fileKey: 'track07.wav|5', artist: null, title: null, album: null, source: 'UNKNOWN',
        status: 'UNKNOWN', fingerprintState: 'NO_MATCH', coverUrl: null },
    ] }));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        {
          provide: PartyService,
          useValue: { currentPartyId: partyId, pin$: new BehaviorSubject('12345'), provider$: new BehaviorSubject('local') },
        },
        { provide: LocalLibraryApi, useValue: api },
      ],
    });
    const fixture = TestBed.createComponent(HostSongs);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture;
  }

  afterEach(() => TestBed.resetTestingModule());

  it('shows the song list of the current party with the German texts', async () => {
    const fixture = await render('p1');
    const el: HTMLElement = fixture.nativeElement;

    expect(el.querySelector('h1')?.textContent).toContain('Songs bearbeiten');
    expect(el.textContent).toContain('Unbekannte Songs sehen Gäste erst, wenn sie einen Namen haben.');
    expect(el.querySelector('mv-local-song-list')).not.toBeNull();
    expect(api.list).toHaveBeenCalledWith('p1');
    expect(el.textContent).toContain('track07.wav');
    fixture.destroy();
  });

  it('shows no list without a party', async () => {
    const fixture = await render(null);

    expect(fixture.nativeElement.querySelector('mv-local-song-list')).toBeNull();
    expect(api.list).not.toHaveBeenCalled();
    fixture.destroy();
  });
});
