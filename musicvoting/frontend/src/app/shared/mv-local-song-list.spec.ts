import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { MvLocalSongList } from './mv-local-song-list';
import { HostLocalTrack, LocalLibraryApi } from '../services/local-library';

const track = (over: Partial<HostLocalTrack>): HostLocalTrack => ({
  id: 't1', fileKey: 'Musik/track07.wav|10', artist: null, title: null, album: null,
  source: 'UNKNOWN', status: 'UNKNOWN', fingerprintState: 'NO_MATCH', coverUrl: null, ...over,
});

describe('MvLocalSongList (local-library spec "Host Corrects Song Details for the Party")', () => {
  let api: jasmine.SpyObj<LocalLibraryApi>;

  function render(tracks: HostLocalTrack[]) {
    api.list.and.returnValue(of({ tracks }));
    const fixture = TestBed.createComponent(MvLocalSongList);
    fixture.componentRef.setInput('partyId', 'p1');
    fixture.detectChanges();
    return fixture;
  }

  beforeEach(() => {
    api = jasmine.createSpyObj<LocalLibraryApi>('LocalLibraryApi', ['list', 'correct']);
    TestBed.configureTestingModule({ providers: [{ provide: LocalLibraryApi, useValue: api }] });
  });

  it('shows why a song is hidden from guests', async () => {
    const fixture = render([
      track({ id: 'a', status: 'UNKNOWN' }),
      track({ id: 'b', status: 'UNPLAYABLE', artist: 'A', title: 'B' }),
      track({ id: 'c', status: 'MISSING', artist: 'A', title: 'C' }),
      track({ id: 'd', status: 'DUPLICATE', artist: 'A', title: 'D' }),
    ]);
    await fixture.whenStable();
    fixture.detectChanges();
    const text = fixture.nativeElement.textContent;
    expect(text).toContain('Unbekannt');
    expect(text).toContain('In diesem Browser nicht abspielbar');
    expect(text).toContain('Datei fehlt');
    expect(text).toContain('Doppelt');
    expect(text).toContain('track07.wav');
  });

  it('saving sends the correction and updates the row', async () => {
    const fixture = render([track({})]);
    await fixture.whenStable();
    api.correct.and.returnValue(of(track({ artist: 'Die Ärzte', title: 'Schrei nach Liebe', status: 'OK', source: 'HOST' })));
    const comp = fixture.componentInstance;
    comp.startEdit(comp.tracks()[0]);
    fixture.detectChanges();
    const form: HTMLFormElement = fixture.nativeElement.querySelector('form.edit');
    (form.querySelector('input[name="artist"]') as HTMLInputElement).value = 'Die Ärzte';
    (form.querySelector('input[name="title"]') as HTMLInputElement).value = 'Schrei nach Liebe';
    await comp.save({ preventDefault: () => {}, target: form } as unknown as Event, comp.tracks()[0]);
    expect(api.correct).toHaveBeenCalledWith('p1', 't1', { artist: 'Die Ärzte', title: 'Schrei nach Liebe', album: '' });
    expect(comp.tracks()[0].status).toBe('OK');
    expect(comp.editing()).toBeNull();
  });

  it('shows an error when saving fails and keeps the form open', async () => {
    const fixture = render([track({})]);
    await fixture.whenStable();
    api.correct.and.returnValue(throwError(() => new Error('500')));
    const comp = fixture.componentInstance;
    comp.startEdit(comp.tracks()[0]);
    fixture.detectChanges();
    const form: HTMLFormElement = fixture.nativeElement.querySelector('form.edit');
    (form.querySelector('input[name="artist"]') as HTMLInputElement).value = 'A';
    (form.querySelector('input[name="title"]') as HTMLInputElement).value = 'B';
    await comp.save({ preventDefault: () => {}, target: form } as unknown as Event, comp.tracks()[0]);
    expect(comp.error()).toBe('Speichern hat nicht geklappt. Bitte versuche es erneut.');
    expect(comp.editing()).toBe('t1');
  });

  it('the inputs and the edit button are labelled', async () => {
    const fixture = render([track({})]);
    await fixture.whenStable();
    fixture.componentInstance.startEdit(fixture.componentInstance.tracks()[0]);
    fixture.detectChanges();
    const root: HTMLElement = fixture.nativeElement;
    expect(root.querySelector('.edit-btn')?.getAttribute('aria-label')).toBe('Song bearbeiten: track07.wav');
    expect(root.querySelectorAll('form.edit label input').length).toBe(3);
  });
});
