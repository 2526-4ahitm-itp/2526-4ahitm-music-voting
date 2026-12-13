import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideZonelessChangeDetection } from '@angular/core';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { LocalLibraryApi, LocalTrackUpload, STATUS_REASON } from './local-library';

/**
 * REST client of a local folder party: each method must hit the endpoint the backend
 * (LocalLibraryResource) serves, with the right verb and body.
 */
describe('LocalLibraryApi', () => {
  let api: LocalLibraryApi;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideZonelessChangeDetection(), provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(LocalLibraryApi);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  it('upload posts one batch with the total number of audio files', () => {
    const track: LocalTrackUpload = {
      fileKey: 'a.mp3|1', contentHash: null, mimeType: 'audio/mpeg', playable: true, durationMs: 1000,
      artist: 'A', title: 'B', album: null, source: 'TAG', cover: null,
    };
    let result: unknown;
    api.upload('p1', [track], 42).subscribe(r => (result = r));

    const req = httpMock.expectOne('/api/party/p1/local/tracks');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ tracks: [track], totalFiles: 42 });
    req.flush({ created: 1, updated: 0, rejected: 0, limitReached: false, tracks: { 'a.mp3|1': 't1' } });
    expect(result).toEqual(jasmine.objectContaining({ created: 1, tracks: { 'a.mp3|1': 't1' } }));
  });

  it('reattach posts the file keys of the folder', () => {
    api.reattach('p1', ['a.mp3|1', 'b.mp3|2']).subscribe();

    const req = httpMock.expectOne('/api/party/p1/local/reattach');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ fileKeys: ['a.mp3|1', 'b.mp3|2'] });
    req.flush({ matched: 2, missing: 0, unknownFileKeys: [], tracks: {} });
  });

  it('sendFingerprints posts the list as the body', () => {
    const items = [{ trackId: 't1', fingerprint: 'AQAA', durationSeconds: 180 }];
    let result: unknown;
    api.sendFingerprints('p1', items).subscribe(r => (result = r));

    const req = httpMock.expectOne('/api/party/p1/local/fingerprints');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(items);
    req.flush({ queued: 1, configured: true });
    expect(result).toEqual({ queued: 1, configured: true });
  });

  it('status and list are plain GETs', () => {
    api.status('p1').subscribe();
    api.list('p1').subscribe();

    const status = httpMock.expectOne('/api/party/p1/local/status');
    const list = httpMock.expectOne(r => r.url === '/api/party/p1/local/tracks' && r.method === 'GET');
    expect(status.request.method).toBe('GET');
    status.flush({});
    list.flush({ tracks: [] });
  });

  it('correct patches artist, title and album of one track', () => {
    const values = { artist: 'Die Ärzte', title: 'Schrei nach Liebe', album: '' };
    api.correct('p1', 't1', values).subscribe();

    const req = httpMock.expectOne('/api/party/p1/local/tracks/t1');
    expect(req.request.method).toBe('PATCH');
    expect(req.request.body).toEqual(values);
    req.flush({});
  });

  it('playerReady posts an empty body and returns the song to resume', () => {
    let result: unknown;
    api.playerReady('p1').subscribe(r => (result = r));

    const req = httpMock.expectOne('/api/party/p1/local/player/ready');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({});
    const current = { trackId: 't1', uri: 'local:t1', positionMs: 5000, paused: false };
    req.flush({ ready: true, current });
    expect(result).toEqual({ ready: true, current });
  });

  it('playbackFailed reports the track id', () => {
    api.playbackFailed('p1', 't9').subscribe();

    const req = httpMock.expectOne('/api/party/p1/local/playback/failed');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ trackId: 't9' });
    req.flush({});
  });

  it('STATUS_REASON uses the German texts of the local-library spec and hides nothing for OK', () => {
    expect(STATUS_REASON.OK).toBeNull();
    expect(STATUS_REASON.UNKNOWN).toBe('Unbekannt');
    expect(STATUS_REASON.UNPLAYABLE).toBe('In diesem Browser nicht abspielbar');
    expect(STATUS_REASON.MISSING).toBe('Datei fehlt');
    expect(STATUS_REASON.DUPLICATE).toBe('Doppelt');
  });
});
