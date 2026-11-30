import { of } from 'rxjs';
import { Startpage } from './startpage';

/** TV page of a local folder party (local-library spec "TV Requires One Click Before Audio Plays"). */
describe('Startpage – local folder party', () => {
  let localPlayer: any;
  let folderAccess: any;
  let recognition: any;
  let http: any;
  let comp: Startpage;

  beforeEach(() => {
    localPlayer = {
      unlock: jasmine.createSpy('unlock').and.resolveTo(true),
      handleEvent: jasmine.createSpy('handleEvent').and.returnValue(true),
      stop: jasmine.createSpy('stop'),
    };
    folderAccess = {
      pickFolder: jasmine.createSpy('pickFolder').and.resolveTo({ files: [], totalAudioFiles: 0 }),
      reopenRememberedFolder: jasmine.createSpy('reopenRememberedFolder').and.resolveTo(null),
      fileForTrack: () => null,
    };
    recognition = { reattach: jasmine.createSpy('reattach').and.resolveTo(undefined) };
    http = { get: jasmine.createSpy('get').and.returnValue(of({ track: null })), post: jasmine.createSpy('post').and.returnValue(of({})) };
    comp = new Startpage(
      { disconnectPlayer: () => Promise.resolve(), getQueue: () => of({ queue: [] }) } as any,
      { run: (fn: () => void) => fn() } as any,
      http,
      { detectChanges: () => {} } as any,
      null as any,
      null as any,
      { navigate: jasmine.createSpy('navigate') } as any,
      undefined,
      localPlayer,
      folderAccess,
      recognition,
      undefined,
    );
    comp.isLocal = true;
    (comp as any).partyId = 'p1';
  });

  it('Firefox/Safari after a reload: choosing the folder reattaches it and unlocks audio in one click', async () => {
    comp.localStep = 'choose';
    await comp.startLocal();
    expect(folderAccess.pickFolder).toHaveBeenCalledWith('p1');
    expect(recognition.reattach).toHaveBeenCalled();
    expect(localPlayer.unlock).toHaveBeenCalled();
    expect(comp.localStep).toBe('none');
  });

  it('Chrome/Edge: a refused permission asks to choose the folder instead', async () => {
    comp.localStep = 'allow';
    await comp.startLocal();
    expect(folderAccess.reopenRememberedFolder).toHaveBeenCalledWith('p1');
    expect(localPlayer.unlock).not.toHaveBeenCalled();
    expect(comp.localStep).toBe('choose');
    expect(comp.localError).toBe('Kein Zugriff auf den Ordner. Bitte wähle ihn erneut.');
  });

  it('folder still in memory: the click only unlocks audio', async () => {
    comp.localStep = 'start';
    await comp.startLocal();
    expect(folderAccess.pickFolder).not.toHaveBeenCalled();
    expect(localPlayer.unlock).toHaveBeenCalled();
  });

  it('if the browser still blocks sound, the start button stays with a hint', async () => {
    localPlayer.unlock.and.resolveTo(false);
    comp.localStep = 'start';
    await comp.startLocal();
    expect(comp.localStep).toBe('start');
    expect(comp.localError).toBe('Der Browser hat die Wiedergabe blockiert. Klick noch einmal auf „Party starten“.');
  });

  it('opened from the setup in the same tab, the TV is ready without the start screen', async () => {
    folderAccess.hasFolder = () => true;
    localPlayer.attach = () => {};
    localPlayer.state = () => ({ trackId: null, positionMs: 0, durationMs: 0, paused: true });
    (comp as any).injector = { get: () => null };
    spyOn(comp, 'loadPlaylist').and.resolveTo(undefined);
    await (comp as any).initLocalPlayer('p1').catch(() => undefined);
    expect(localPlayer.unlock).toHaveBeenCalled();
    expect(comp.localStep).toBe('none');
  });

  it('local playback commands from SSE go to the folder player', () => {
    (comp as any).startLoginEventStream = (Startpage.prototype as any).startLoginEventStream;
    const sources: any[] = [];
    const Original = (window as any).EventSource;
    (window as any).EventSource = function (this: any, url: string) { this.url = url; this.close = () => {}; sources.push(this); };
    try {
      (comp as any).startLoginEventStream();
      sources[0].onmessage({ data: JSON.stringify({ type: 'local-play', payload: { trackId: 't1', positionMs: '0' } }) });
      expect(localPlayer.handleEvent).toHaveBeenCalledWith('local-play', { trackId: 't1', positionMs: '0' });
    } finally {
      (window as any).EventSource = Original;
    }
  });
});
