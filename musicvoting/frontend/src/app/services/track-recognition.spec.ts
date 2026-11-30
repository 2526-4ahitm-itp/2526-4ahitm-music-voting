import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { guessFromPath, TrackRecognitionService, UPLOAD_BATCH } from './track-recognition';
import { LocalLibraryApi } from './local-library';
import { LocalFile } from './folder-access';

describe('guessFromPath (design D5 step 1)', () => {
  const cases: [string, string | null, string | null, string | null][] = [
    ['ABBA - Dancing Queen.mp3', 'ABBA', 'Dancing Queen', null],
    ['03 - Queen - Bohemian Rhapsody.mp3', 'Queen', 'Bohemian Rhapsody', null],
    ['Queen – Radio Ga Ga.flac', 'Queen', 'Radio Ga Ga', null],
    ['Die_Ärzte_-_Schrei_nach_Liebe.mp3', 'Die Ärzte', 'Schrei nach Liebe', null],
    ['Queen/A Night at the Opera/11 Bohemian Rhapsody.mp3', 'Queen', 'Bohemian Rhapsody', 'A Night at the Opera'],
    ['Testband/Testalbum/01. Erster Ton.mp3', 'Testband', 'Erster Ton', 'Testalbum'],
    ['Party/AC-DC - Thunderstruck [HQ].mp3', 'AC-DC', 'Thunderstruck', 'Party'],
    ['Mix/1-02 Artist - Song (Live).wav', 'Artist', 'Song (Live)', 'Mix'],
    ['50 Cent - In Da Club.mp3', '50 Cent', 'In Da Club', null],
    ['track07.wav', null, null, null],
    ['Neuer Ordner (3)/a.mp3', null, null, null],
  ];
  for (const [path, artist, title, album] of cases) {
    it(`"${path}"`, () => {
      expect(guessFromPath(path)).toEqual({ artist, title, album });
    });
  }
});

describe('TrackRecognitionService', () => {
  let api: jasmine.SpyObj<LocalLibraryApi>;
  let service: TrackRecognitionService;

  const fakeFile = (i: number): LocalFile => ({
    fileKey: `f${i}.mp3|1`, relativePath: `f${i}.mp3`, size: 1, mimeType: 'audio/mpeg', playable: true,
    file: new File(['x'], `f${i}.mp3`),
  });

  beforeEach(() => {
    api = jasmine.createSpyObj<LocalLibraryApi>('LocalLibraryApi', ['upload', 'status', 'list', 'sendFingerprints', 'reattach']);
    api.upload.and.returnValue(of({ created: 0, updated: 0, rejected: 0, limitReached: false, tracks: {} }));
    api.status.and.returnValue(of({ acoustidConfigured: false } as any));
    TestBed.configureTestingModule({ providers: [{ provide: LocalLibraryApi, useValue: api }] });
    service = TestBed.inject(TrackRecognitionService);
    spyOn(service, 'describe').and.callFake(async f => ({
      fileKey: f.fileKey, contentHash: null, mimeType: f.mimeType, playable: true, durationMs: null,
      artist: 'A', title: 'T', album: null, source: 'TAG', cover: null,
    }));
  });

  it('uploads 450 files in 3 requests of at most 200', async () => {
    const files = Array.from({ length: 450 }, (_, i) => fakeFile(i));
    await service.scan('p1', files, 450);
    expect(api.upload).toHaveBeenCalledTimes(3);
    const sizes = api.upload.calls.allArgs().map(args => args[1].length);
    expect(sizes).toEqual([UPLOAD_BATCH, UPLOAD_BATCH, 50]);
    expect(service.progress().read).toBe(450);
  });

  it('without an AcoustID key nothing is fingerprinted and the scan ends', async () => {
    const fp = spyOn(service, 'fingerprint');
    await service.scan('p1', [fakeFile(1)], 1);
    expect(fp).not.toHaveBeenCalled();
    expect(api.sendFingerprints).not.toHaveBeenCalled();
    expect(service.progress().phase).toBe('done');
  });

  it('flags the 5000 limit when the folder had more audio files', async () => {
    await service.scan('p1', [fakeFile(1)], 8000);
    expect(service.progress().limitReached).toBeTrue();
  });

  it('fingerprints only files the backend reports as pending', async () => {
    api.status.and.returnValue(of({ acoustidConfigured: true } as any));
    api.list.and.returnValue(of({ tracks: [
      { id: 't1', fileKey: 'f1.mp3|1', fingerprintState: 'PENDING', status: 'OK' },
      { id: 't2', fileKey: 'f2.mp3|1', fingerprintState: 'DONE', status: 'OK' },
    ] as any }));
    api.sendFingerprints.and.returnValue(of({ queued: 1, configured: true }));
    spyOn(service, 'fingerprint').and.resolveTo({ fingerprint: 'AQAA', durationSeconds: 30 });
    await service.scan('p1', [fakeFile(1), fakeFile(2)], 2);
    expect(api.sendFingerprints).toHaveBeenCalledOnceWith('p1', [{ trackId: 't1', fingerprint: 'AQAA', durationSeconds: 30 }]);
  });
});
