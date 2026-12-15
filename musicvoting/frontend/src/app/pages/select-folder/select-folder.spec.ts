import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { of, throwError } from 'rxjs';
import { SelectFolder } from './select-folder';
import { LocalLibraryApi } from '../../services/local-library';
import { PartyService } from '../../services/party.service';
import { TrackRecognitionService } from '../../services/track-recognition';
import { signal } from '@angular/core';
import { FolderAccessService } from '../../services/folder-access';

describe('SelectFolder (local-library spec "Host Chooses a Music Folder During Setup")', () => {
  let api: jasmine.SpyObj<LocalLibraryApi>;
  let folder: jasmine.SpyObj<FolderAccessService>;
  let scan: jasmine.Spy;
  const progress = signal({ phase: 'done' as const, read: 3, total: 3, fingerprinted: 0, fingerprintTotal: 0, limitReached: false });

  function status(visible: number, acoustidConfigured = true) {
    return { total: 3, visible, unknown: 3 - visible, problems: 0, duplicates: 0, fingerprintPending: 0,
      fingerprinted: 0, acoustidConfigured, maxTracks: 5000, playerReady: false };
  }

  beforeEach(() => {
    api = jasmine.createSpyObj<LocalLibraryApi>('LocalLibraryApi', ['status', 'list']);
    api.list.and.returnValue(of({ tracks: [] }));
    folder = jasmine.createSpyObj<FolderAccessService>('FolderAccessService', ['pickFolder']);
    scan = jasmine.createSpy('scan').and.resolveTo(undefined);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: LocalLibraryApi, useValue: api },
        { provide: PartyService, useValue: { currentPartyId: 'p1' } },
        { provide: TrackRecognitionService, useValue: { progress, scan } },
        { provide: FolderAccessService, useValue: folder },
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

  it('says that recognition continues only while songs are looked up', async () => {
    const note = 'Die Erkennung läuft weiter, auch wenn du schon weitermachst.';
    for (const [pending, configured, shown] of [[2, true, true], [0, true, false], [2, false, false]] as const) {
      const fixture = await render(1, configured);
      fixture.componentInstance.status.set({ ...status(1, configured), fingerprintPending: pending });
      fixture.detectChanges();
      expect(fixture.nativeElement.textContent.includes(note)).toBe(shown);
      fixture.destroy();
    }
  });

  describe('chooseFolder', () => {
    const audioFile = { fileKey: 'a.mp3|1', relativePath: 'a.mp3', size: 1, mimeType: 'audio/mpeg', playable: true,
      file: new File(['1'], 'a.mp3') };

    it('starts reading the chosen files in the background and refreshes the counters', async () => {
      const fixture = await render(0);
      folder.pickFolder.and.resolveTo({ files: [audioFile], totalAudioFiles: 7 });
      api.status.calls.reset();

      await fixture.componentInstance.chooseFolder();
      await fixture.whenStable();

      expect(folder.pickFolder).toHaveBeenCalledWith('p1');
      expect(scan).toHaveBeenCalledWith('p1', [audioFile], 7);
      expect(api.status).toHaveBeenCalledWith('p1');
      expect(fixture.componentInstance.error()).toBeNull();
      expect(fixture.componentInstance.picking()).toBeFalse();
      fixture.destroy();
    });

    it('says so when the folder has no music files', async () => {
      const fixture = await render(0);
      folder.pickFolder.and.resolveTo({ files: [], totalAudioFiles: 0 });

      await fixture.componentInstance.chooseFolder();

      expect(fixture.componentInstance.error()).toBe('In diesem Ordner sind keine Musikdateien.');
      expect(scan).not.toHaveBeenCalled();
      fixture.destroy();
    });

    it('shows nothing when the host closes the dialog', async () => {
      const fixture = await render(0);
      folder.pickFolder.and.rejectWith(new DOMException('Kein Ordner gewählt', 'AbortError'));

      await fixture.componentInstance.chooseFolder();

      expect(fixture.componentInstance.error()).toBeNull();
      fixture.destroy();
    });

    it('shows an error when the folder cannot be opened', async () => {
      const fixture = await render(0);
      folder.pickFolder.and.rejectWith(new Error('permission'));

      await fixture.componentInstance.chooseFolder();

      expect(fixture.componentInstance.error()).toBe('Der Ordner konnte nicht geöffnet werden. Bitte versuche es erneut.');
      fixture.destroy();
    });

    it('asks to choose the folder again when reading fails', async () => {
      const fixture = await render(0);
      folder.pickFolder.and.resolveTo({ files: [audioFile], totalAudioFiles: 1 });
      scan.and.rejectWith(new Error('read error'));

      await fixture.componentInstance.chooseFolder();
      await fixture.whenStable();

      expect(fixture.componentInstance.error())
        .toBe('Der Ordner konnte nicht vollständig gelesen werden. Bitte wähle ihn erneut.');
      fixture.destroy();
    });
  });

  it('"Weiter" does not navigate while no song is visible', async () => {
    const fixture = await render(0);
    const nav = spyOn(TestBed.inject(Router), 'navigate');

    fixture.componentInstance.continue();

    expect(nav).not.toHaveBeenCalled();
    fixture.destroy();
  });

  it('keeps the last counters when a status poll fails', async () => {
    const fixture = await render(2);
    api.status.and.returnValue(throwError(() => new Error('offline')));

    await fixture.componentInstance.refreshStatus();

    expect(fixture.componentInstance.status()?.visible).toBe(2);
    fixture.destroy();
  });
});
