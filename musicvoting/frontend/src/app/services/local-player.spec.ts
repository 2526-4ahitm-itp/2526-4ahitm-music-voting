import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { LocalPlayerService } from './local-player';
import { LocalLibraryApi } from './local-library';
import { FolderAccessService } from './folder-access';
import { TrackRecognitionService } from './track-recognition';

/** Fake <audio>: records src/currentTime and lets the test fire media events. */
class FakeAudio extends EventTarget {
  src = '';
  currentTime = 0;
  duration = 180;
  paused = true;
  muted = false;
  play = jasmine.createSpy('play').and.callFake(() => { this.paused = false; return Promise.resolve(); });
  pause = jasmine.createSpy('pause').and.callFake(() => { this.paused = true; });
  removeAttribute(name: string) { if (name === 'src') this.src = ''; }
}

describe('LocalPlayerService (design D11)', () => {
  let api: jasmine.SpyObj<LocalLibraryApi>;
  let folder: jasmine.SpyObj<FolderAccessService>;
  let player: LocalPlayerService;
  let audio: FakeAudio;

  beforeEach(() => {
    api = jasmine.createSpyObj<LocalLibraryApi>('LocalLibraryApi', ['playbackFailed', 'playerReady']);
    api.playbackFailed.and.returnValue(of({}));
    folder = jasmine.createSpyObj<FolderAccessService>('FolderAccessService', ['fileForTrack']);
    TestBed.configureTestingModule({
      providers: [
        { provide: LocalLibraryApi, useValue: api },
        { provide: FolderAccessService, useValue: folder },
        { provide: TrackRecognitionService, useValue: { pauseFingerprinting: () => {} } },
      ],
    });
    player = TestBed.inject(LocalPlayerService);
    audio = new FakeAudio();
    player.attach('p1', audio as unknown as HTMLAudioElement);
  });

  it('local-play sets the file and the position and plays', async () => {
    folder.fileForTrack.and.returnValue(new File(['x'], 'a.mp3'));
    expect(player.handleEvent('local-play', { trackId: 't1', positionMs: '42000' })).toBeTrue();
    await Promise.resolve();
    await Promise.resolve();
    expect(audio.src).toMatch(/^blob:/);
    expect(audio.currentTime).toBe(42);
    expect(audio.play).toHaveBeenCalled();
    expect(player.state().trackId).toBe('t1');
  });

  it('the song end asks for the next song', async () => {
    folder.fileForTrack.and.returnValue(new File(['x'], 'a.mp3'));
    await player.play('t1', 0);
    const ended = jasmine.createSpy('onEnded');
    player.onEnded = ended;
    audio.dispatchEvent(new Event('ended'));
    expect(ended).toHaveBeenCalled();
  });

  it('the end of the silent unlock sound does not start a song', () => {
    const ended = jasmine.createSpy('onEnded');
    player.onEnded = ended;
    audio.dispatchEvent(new Event('ended'));
    expect(ended).not.toHaveBeenCalled();
  });

  it('a file the browser cannot decode is reported as failed', async () => {
    folder.fileForTrack.and.returnValue(new File(['x'], 'a.mp3'));
    await player.play('t9', 0);
    audio.dispatchEvent(new Event('error'));
    expect(api.playbackFailed).toHaveBeenCalledWith('p1', 't9');
  });

  it('a track whose file is not in the folder is reported as failed', async () => {
    folder.fileForTrack.and.returnValue(null);
    await player.play('missing', 0);
    expect(api.playbackFailed).toHaveBeenCalledWith('p1', 'missing');
  });

  it('local-pause pauses; unrelated events are ignored', () => {
    expect(player.handleEvent('local-pause', {})).toBeTrue();
    expect(audio.pause).toHaveBeenCalled();
    expect(player.handleEvent('queue-updated', {})).toBeFalse();
  });

  it('becomes ready without a click when the browser allows sound, and resumes the current song', async () => {
    folder.fileForTrack.and.returnValue(new File(['x'], 'a.mp3'));
    api.playerReady.and.returnValue(of({ ready: true, current: { trackId: 't1', uri: 'local:t1', positionMs: 5000, paused: false } }));
    expect(await player.unlock()).toBeTrue();
    expect(api.playerReady).toHaveBeenCalledWith('p1');
    expect(audio.currentTime).toBe(5);
    expect(player.state().trackId).toBe('t1');
  });

  it('stays not ready while the browser blocks sound', async () => {
    audio.play.and.returnValue(Promise.reject(new DOMException('blocked', 'NotAllowedError')));
    expect(await player.unlock()).toBeFalse();
    expect(api.playerReady).not.toHaveBeenCalled();
  });
});
