import { TestBed } from '@angular/core/testing';
import { FolderAccessService, MAX_LOCAL_TRACKS, fileKeyOf, isAudioPath, stripRoot } from './folder-access';

/** A fake read-only directory handle; any write-like call fails the test (spec: files are never changed). */
function fakeDir(name: string, children: Record<string, Blob | Record<string, any>>): any {
  const forbidden = () => fail('a write method of the folder was called');
  return {
    kind: 'directory', name,
    removeEntry: forbidden, getFileHandle: forbidden, getDirectoryHandle: forbidden, move: forbidden,
    async *values() {
      for (const [child, value] of Object.entries(children)) {
        if (value instanceof Blob) {
          yield { kind: 'file', name: child, createWritable: forbidden, move: forbidden, remove: forbidden,
            getFile: async () => new File([value], child) };
        } else {
          yield fakeDir(child, value);
        }
      }
    },
    queryPermission: async () => 'granted',
    requestPermission: async () => 'granted',
  };
}

describe('FolderAccessService (design D3)', () => {
  let service: FolderAccessService;
  beforeEach(() => {
    TestBed.configureTestingModule({});
    service = TestBed.inject(FolderAccessService);
  });

  it('keeps only audio files, sorted by path, with "path|size" keys', () => {
    const content = service.collect([
      { path: 'b/zwei.mp3', file: new File(['12'], 'zwei.mp3') },
      { path: 'notiz.txt', file: new File(['x'], 'notiz.txt') },
      { path: 'a/eins.wav', file: new File(['1'], 'eins.wav') },
    ]);
    expect(content.files.map(f => f.fileKey)).toEqual(['a/eins.wav|1', 'b/zwei.mp3|2']);
    expect(content.totalAudioFiles).toBe(2);
    expect(content.files[0].mimeType).toBe('audio/wav');
  });

  it('uses at most 5000 files but reports the real number', () => {
    const entries = Array.from({ length: MAX_LOCAL_TRACKS + 3 }, (_, i) => ({
      path: `s${String(i).padStart(5, '0')}.mp3`, file: new File(['x'], 'x.mp3'),
    }));
    const content = service.collect(entries);
    expect(content.files.length).toBe(MAX_LOCAL_TRACKS);
    expect(content.totalAudioFiles).toBe(MAX_LOCAL_TRACKS + 3);
  });

  it('the picker path and the folder-input path give the same keys', async () => {
    const song = new Blob(['abc']);
    (window as any).showDirectoryPicker = jasmine.createSpy().and.resolveTo(fakeDir('Musik', { Queen: { 'song.mp3': song } }));
    try {
      const viaPicker = await service.pickFolder('p1');
      // <input webkitdirectory> reports "Musik/Queen/song.mp3"; the root folder name is dropped.
      const viaInput = service.collect([{ path: stripRoot('Musik/Queen/song.mp3'), file: new File([song], 'song.mp3') }]);
      expect(viaPicker.files.map(f => f.fileKey)).toEqual(viaInput.files.map(f => f.fileKey));
      expect(viaPicker.files[0].fileKey).toBe(fileKeyOf('Queen/song.mp3', 3));
      expect((window as any).showDirectoryPicker).toHaveBeenCalledWith(jasmine.objectContaining({ mode: 'read' }));
    } finally {
      delete (window as any).showDirectoryPicker;
    }
  });

  it('finds the file of a track after the ids were registered', () => {
    service.collect([{ path: 'a.mp3', file: new File(['1'], 'a.mp3') }]);
    service.registerIds({ 'a.mp3|1': 'track-1' });
    expect(service.fileForTrack('track-1')?.name).toBe('a.mp3');
    expect(service.fileForTrack('unknown')).toBeNull();
  });

  it('recognises audio extensions', () => {
    expect(isAudioPath('x.MP3')).toBeTrue();
    expect(isAudioPath('x.flac')).toBeTrue();
    expect(isAudioPath('cover.jpg')).toBeFalse();
  });
});
