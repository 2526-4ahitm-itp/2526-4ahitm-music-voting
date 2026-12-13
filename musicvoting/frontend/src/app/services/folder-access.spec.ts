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

  it('knows whether a folder was chosen in this page load', () => {
    expect(service.hasFolder()).toBeFalse();
    service.collect([{ path: 'a.mp3', file: new File(['1'], 'a.mp3') }]);
    expect(service.hasFolder()).toBeTrue();
  });

  it('marks files the browser can play', () => {
    const content = service.collect([{ path: 'a.mp3', file: new File(['1'], 'a.mp3') }]);
    expect(content.files[0].playable).toBe(document.createElement('audio').canPlayType('audio/mpeg') !== '');
  });

  /*
   * Firefox and Safari have no showDirectoryPicker: a hidden <input webkitdirectory> is used.
   * The native dialog is replaced by a click handler that "chooses" files or cancels.
   */
  describe('folder input (Firefox/Safari)', () => {
    let picked: HTMLInputElement | null;
    let original: unknown;

    /** Makes the next input.click() choose these files (paths as webkitRelativePath). */
    function choose(files: { path: string; content: string }[] | 'cancel') {
      spyOn(HTMLInputElement.prototype, 'click').and.callFake(function (this: HTMLInputElement) {
        picked = this;
        if (files === 'cancel') {
          this.dispatchEvent(new Event('cancel'));
          return;
        }
        const list = files.map(f => {
          const file = new File([f.content], f.path.split('/').pop()!);
          Object.defineProperty(file, 'webkitRelativePath', { value: f.path });
          return file;
        });
        Object.defineProperty(this, 'files', { value: list, configurable: true });
        this.dispatchEvent(new Event('change'));
      });
    }

    beforeEach(() => {
      picked = null;
      original = (window as any).showDirectoryPicker;
      (window as any).showDirectoryPicker = undefined;
    });

    afterEach(() => {
      (window as any).showDirectoryPicker = original;
    });

    it('uses a read-only folder input and drops the folder name from the paths', async () => {
      choose([
        { path: 'Musik/Queen/b.mp3', content: '22' },
        { path: 'Musik/a.wav', content: '1' },
        { path: 'Musik/notiz.txt', content: 'x' },
      ]);

      const content = await service.pickFolder('p1');

      expect(service.supportsRememberedFolder()).toBeFalse();
      expect(picked!.type).toBe('file');
      expect(picked!.hasAttribute('webkitdirectory')).toBeTrue();
      expect(content.files.map(f => f.fileKey)).toEqual(['a.wav|1', 'Queen/b.mp3|2']);
    });

    it('rejects with AbortError when the host cancels the dialog', async () => {
      choose('cancel');

      await expectAsync(service.pickFolder('p1')).toBeRejectedWith(jasmine.objectContaining({ name: 'AbortError' }));
    });

    it('rejects with AbortError when an empty folder was chosen', async () => {
      choose([]);

      await expectAsync(service.pickFolder('p1')).toBeRejectedWith(jasmine.objectContaining({ name: 'AbortError' }));
    });

    it('cannot remember the folder, so a reload asks to choose it again', async () => {
      expect(await service.rememberedFolderState('p1')).toBe('none');
    });
  });

  /* Chrome/Edge: the folder handle is remembered per party; after a reload it is reopened. */
  describe('remembered folder (Chrome/Edge)', () => {
    let original: unknown;

    beforeEach(() => {
      original = (window as any).showDirectoryPicker;
      (window as any).showDirectoryPicker = () => Promise.reject(new Error('not used here'));
    });

    afterEach(() => {
      (window as any).showDirectoryPicker = original;
    });

    function remembered(handle: any) {
      spyOn(service as any, 'loadHandle').and.resolveTo(handle);
    }

    it('reports "none" when no folder was remembered for the party', async () => {
      remembered(null);
      expect(await service.rememberedFolderState('p1')).toBe('none');
    });

    it('reports "granted" when the browser still allows reading', async () => {
      remembered(fakeDir('Musik', {}));
      expect(await service.rememberedFolderState('p1')).toBe('granted');
    });

    it('reports "prompt" when one click on "Zugriff erlauben" is needed', async () => {
      const dir = fakeDir('Musik', {});
      dir.queryPermission = async () => 'prompt';
      remembered(dir);
      expect(await service.rememberedFolderState('p1')).toBe('prompt');
    });

    it('reopens the folder with read permission only', async () => {
      const dir = fakeDir('Musik', { 'a.mp3': new Blob(['1']) });
      const request = spyOn(dir, 'requestPermission').and.callThrough();
      remembered(dir);

      const content = await service.reopenRememberedFolder('p1');

      expect(request).toHaveBeenCalledWith({ mode: 'read' });
      expect(content!.files.map(f => f.fileKey)).toEqual(['a.mp3|1']);
    });

    it('gives null when the host denies access or nothing was remembered', async () => {
      const dir = fakeDir('Musik', { 'a.mp3': new Blob(['1']) });
      dir.requestPermission = async () => 'denied';
      remembered(dir);
      expect(await service.reopenRememberedFolder('p1')).toBeNull();

      (service as any).loadHandle.and.resolveTo(null);
      expect(await service.reopenRememberedFolder('p1')).toBeNull();
    });
  });
});
