import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { contentHash, FINGERPRINT_BATCH, guessFromPath, TrackRecognitionService, UPLOAD_BATCH } from './track-recognition';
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

  /** Backend list with one PENDING entry per file key. */
  const pending = (keys: string[], status = 'OK') =>
    of({ tracks: keys.map((k, i) => ({ id: `t${i}`, fileKey: k, fingerprintState: 'PENDING', status })) as any });

  it('sends fingerprints in batches of FINGERPRINT_BATCH', async () => {
    const files = Array.from({ length: 12 }, (_, i) => fakeFile(i));
    api.status.and.returnValue(of({ acoustidConfigured: true } as any));
    api.list.and.returnValue(pending(files.map(f => f.fileKey)));
    api.sendFingerprints.and.returnValue(of({ queued: 1, configured: true }));
    spyOn(service, 'fingerprint').and.resolveTo({ fingerprint: 'AQAA', durationSeconds: 30 });

    await service.scan('p1', files, 12);

    const sizes = api.sendFingerprints.calls.allArgs().map(args => args[1].length);
    expect(sizes).toEqual([FINGERPRINT_BATCH, 12 - FINGERPRINT_BATCH]);
    expect(service.progress().fingerprinted).toBe(12);
    expect(service.progress().phase).toBe('done');
  });

  it('skips files that cannot be decoded, but counts them as done', async () => {
    api.status.and.returnValue(of({ acoustidConfigured: true } as any));
    api.list.and.returnValue(pending(['f1.mp3|1', 'f2.mp3|1']));
    api.sendFingerprints.and.returnValue(of({ queued: 1, configured: true }));
    spyOn(service, 'fingerprint').and.returnValues(Promise.resolve(null), Promise.resolve({ fingerprint: 'B', durationSeconds: 9 }));

    await service.scan('p1', [fakeFile(1), fakeFile(2)], 2);

    expect(api.sendFingerprints).toHaveBeenCalledOnceWith('p1', [{ trackId: 't1', fingerprint: 'B', durationSeconds: 9 }]);
    expect(service.progress().fingerprinted).toBe(2);
  });

  it('does not fingerprint songs whose file is missing', async () => {
    api.status.and.returnValue(of({ acoustidConfigured: true } as any));
    api.list.and.returnValue(pending(['f1.mp3|1'], 'MISSING'));
    const fp = spyOn(service, 'fingerprint');

    await service.scan('p1', [fakeFile(1)], 1);

    expect(fp).not.toHaveBeenCalled();
    expect(api.sendFingerprints).not.toHaveBeenCalled();
  });

  it('a new scan stops the background fingerprinting of the previous one', async () => {
    api.status.and.returnValue(of({ acoustidConfigured: true } as any));
    api.list.and.returnValue(pending(['f1.mp3|1', 'f2.mp3|1', 'f3.mp3|1']));
    api.sendFingerprints.and.returnValue(of({ queued: 1, configured: true }));
    let second: Promise<void> | undefined;
    const fp = spyOn(service, 'fingerprint').and.callFake(async () => {
      // While the first file is being fingerprinted, the host chooses the folder again.
      second ??= service.scan('p1', [], 0);
      return { fingerprint: 'A', durationSeconds: 1 };
    });

    await service.scan('p1', [fakeFile(1), fakeFile(2), fakeFile(3)], 3);
    await second;

    expect(fp).toHaveBeenCalledTimes(1);
    expect(api.sendFingerprints).not.toHaveBeenCalled();
  });

  it('reattach reads only the files the catalogue does not know yet', async () => {
    api.reattach.and.returnValue(of({ matched: 1, missing: 0, unknownFileKeys: ['f2.mp3|1'], tracks: {} }));

    await service.reattach('p1', [fakeFile(1), fakeFile(2)], 2);

    expect(api.reattach).toHaveBeenCalledOnceWith('p1', ['f1.mp3|1', 'f2.mp3|1']);
    expect(api.upload).toHaveBeenCalledTimes(1);
    expect(api.upload.calls.mostRecent().args[1].map(t => t.fileKey)).toEqual(['f2.mp3|1']);
  });

  it('reattach without new files uploads nothing and only continues fingerprinting', async () => {
    api.reattach.and.returnValue(of({ matched: 2, missing: 0, unknownFileKeys: [], tracks: {} }));

    await service.reattach('p1', [fakeFile(1), fakeFile(2)], 2);

    expect(api.upload).not.toHaveBeenCalled();
    expect(api.status).toHaveBeenCalledWith('p1');
    expect(service.progress().phase).toBe('done');
  });
});

describe('TrackRecognitionService.describe (tags first, file name as fallback)', () => {
  let service: TrackRecognitionService;

  const localFile = (relativePath: string, content = 'no audio here'): LocalFile => ({
    fileKey: `${relativePath}|${content.length}`, relativePath, size: content.length,
    mimeType: 'audio/mpeg', playable: true, file: new File([content], relativePath.split('/').pop()!),
  });

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [{ provide: LocalLibraryApi, useValue: {} }] });
    service = TestBed.inject(TrackRecognitionService);
  });

  it('uses "Künstler - Titel" from the file name when the file has no tags', async () => {
    const upload = await service.describe(localFile('ABBA - Dancing Queen.mp3'));

    expect(upload.artist).toBe('ABBA');
    expect(upload.title).toBe('Dancing Queen');
    expect(upload.source).toBe('FILENAME');
    expect(upload.cover).toBeNull();
  });

  it('marks a file without tags and without a usable name as UNKNOWN', async () => {
    const upload = await service.describe(localFile('track07.mp3'));

    expect(upload.artist).toBeNull();
    expect(upload.title).toBeNull();
    expect(upload.source).toBe('UNKNOWN');
    expect(upload.contentHash).toMatch(/^[0-9a-f]{64}$/);
  });
});

describe('contentHash (checksum and recognition cache key)', () => {
  it('is a SHA-256 hex string that is the same for the same content', async () => {
    const a = await contentHash(new Blob(['same bytes']));
    const b = await contentHash(new Blob(['same bytes']));

    expect(a).toMatch(/^[0-9a-f]{64}$/);
    expect(a).toBe(b);
  });

  it('differs for different content', async () => {
    expect(await contentHash(new Blob(['one']))).not.toBe(await contentHash(new Blob(['two'])));
  });
});
