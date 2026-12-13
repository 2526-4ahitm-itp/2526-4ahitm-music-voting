import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withXhr } from '@angular/common/http';
import { provideHttpClientTesting, HttpTestingController } from '@angular/common/http/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { SpotifyWebPlayerService } from './spotify-player';
import { PartyService } from './party.service';

describe('SpotifyWebPlayerService', () => {
  let service: SpotifyWebPlayerService;
  let httpMock: HttpTestingController;
  let partyService: { currentPartyId: string | null; deviceId?: string };

  beforeEach(() => {
    partyService = { currentPartyId: null };

    TestBed.configureTestingModule({
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(withXhr()),
        provideHttpClientTesting(),
        { provide: PartyService, useValue: partyService },
      ],
    });
    service = TestBed.inject(SpotifyWebPlayerService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  it('getQueue requests the queue endpoint for the active party', () => {
    partyService.currentPartyId = 'party-1';

    service.getQueue().subscribe();

    const req = httpMock.expectOne('/api/party/party-1/track/queue');
    expect(req.request.method).toBe('GET');
    req.flush({ queue: [] });
  });

  it('getQueue returns EMPTY when there is no active party', (done) => {
    spyOn(console, 'warn');

    service.getQueue().subscribe({ complete: () => done() });

    httpMock.expectNone('/api/party/null/track/queue');
    expect(console.warn).toHaveBeenCalled();
  });

  it('addToPlaylist posts the uri with the deviceId and emits a queue update', () => {
    partyService.currentPartyId = 'party-1';
    partyService.deviceId = 'device-1';
    const updates: void[] = [];
    service.getQueueUpdates().subscribe(() => updates.push(undefined));

    service.addToPlaylist('spotify:track:abc').subscribe();

    // deviceId identifies the guest for the per-guest add limit (guest spec "Guest Add Limit per Minute").
    const req = httpMock.expectOne('/api/party/party-1/track/addToPlaylist?deviceId=device-1');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(['spotify:track:abc']);
    req.flush({ status: 'added' });

    expect(updates.length).toBe(1);
  });

  it('addToPlaylist returns EMPTY when there is no active party', (done) => {
    spyOn(console, 'warn');

    service.addToPlaylist('spotify:track:abc').subscribe({ complete: () => done() });

    httpMock.expectNone('/api/party/null/track/addToPlaylist');
    expect(console.warn).toHaveBeenCalled();
  });

  it('playTrack puts the uri to the play endpoint', () => {
    partyService.currentPartyId = 'party-1';

    service.playTrack('spotify:track:abc');

    const req = httpMock.expectOne('/api/party/party-1/track/play');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({ uri: 'spotify:track:abc' });
    req.flush({});
  });

  it('playTrack does nothing when there is no active party', () => {
    spyOn(console, 'warn');

    service.playTrack('spotify:track:abc');

    httpMock.expectNone('/api/party/null/track/play');
    expect(console.warn).toHaveBeenCalled();
  });

  it('login does nothing when there is no active party', () => {
    spyOn(console, 'warn');

    service.login();

    expect(console.warn).toHaveBeenCalled();
  });

  it('getCurrentState returns null when no player is connected', async () => {
    const result = await service.getCurrentState();

    expect(result).toBeNull();
  });

  it('getCurrentState returns the SDK state when a player is connected', async () => {
    const player = { getCurrentState: jasmine.createSpy('getCurrentState').and.resolveTo({ position: 1000 }) };
    (service as any).player = player;

    const result = await service.getCurrentState();

    expect(result).toEqual({ position: 1000 });
  });

  it('getCurrentState returns null and warns when the SDK call throws', async () => {
    spyOn(console, 'warn');
    const player = { getCurrentState: jasmine.createSpy('getCurrentState').and.rejectWith(new Error('boom')) };
    (service as any).player = player;

    const result = await service.getCurrentState();

    expect(result).toBeNull();
    expect(console.warn).toHaveBeenCalled();
  });

  it('initPlayer does nothing outside of /startpage', async () => {
    expect(window.location.pathname).not.toContain('/startpage');

    await service.initPlayer(true);

    httpMock.expectNone(() => true);
  });

  it('provideOAuthToken fetches a fresh token on every SDK request', () => {
    (service as any).token = 'start-token';
    const received: string[] = [];

    service.provideOAuthToken('p1', (t) => received.push(t));
    httpMock.expectOne('/api/party/p1/spotify/token').flush('token-1');
    service.provideOAuthToken('p1', (t) => received.push(t));
    httpMock.expectOne('/api/party/p1/spotify/token').flush('token-2');

    expect(received).toEqual(['token-1', 'token-2']);
    expect((service as any).token).toBe('token-2');
  });

  it('provideOAuthToken falls back to the last token when the request fails', () => {
    (service as any).token = 'last-token';
    spyOn(console, 'warn');
    const cb = jasmine.createSpy('cb');

    service.provideOAuthToken('p1', cb);
    httpMock.expectOne('/api/party/p1/spotify/token')
      .flush('boom', { status: 500, statusText: 'Server Error' });

    expect(cb).toHaveBeenCalledWith('last-token');
  });

  it('provideOAuthToken keeps the last token when the backend returns an empty token', () => {
    (service as any).token = 'last-token';
    const cb = jasmine.createSpy('cb');

    service.provideOAuthToken('p1', cb);
    httpMock.expectOne('/api/party/p1/spotify/token').flush('');

    expect(cb).toHaveBeenCalledWith('last-token');
    expect((service as any).token).toBe('last-token');
  });

  it('disconnectPlayer does nothing when no player is connected', async () => {
    await expectAsync(service.disconnectPlayer()).toBeResolved();
  });

  it('disconnectPlayer pauses and disconnects the SDK player', async () => {
    const player = {
      pause: jasmine.createSpy('pause').and.resolveTo(undefined),
      disconnect: jasmine.createSpy('disconnect').and.resolveTo(undefined),
    };
    (service as any).player = player;

    await service.disconnectPlayer();

    expect(player.pause).toHaveBeenCalled();
    expect(player.disconnect).toHaveBeenCalled();
    expect((service as any).player).toBeNull();
  });

  it('getPlayerStatus emits player state changes', () => {
    const states: any[] = [];
    service.getPlayerStatus().subscribe((state) => states.push(state));

    (service as any).playerStateSubject.next({ position: 5000 });

    expect(states).toEqual([{ position: 5000 }]);
  });

  it('getQueueUpdates emits when the queue is updated', () => {
    let updates = 0;
    service.getQueueUpdates().subscribe(() => updates++);

    (service as any).queueUpdatedSubject.next();

    expect(updates).toBe(1);
  });

  it('getQueue with a deviceId appends it as a query param', () => {
    partyService.currentPartyId = 'party-1';

    service.getQueue('my-device').subscribe();

    const req = httpMock.expectOne('/api/party/party-1/track/queue?deviceId=my-device');
    expect(req.request.method).toBe('GET');
    req.flush({ queue: [] });
  });

  it('getQueue without a deviceId uses the plain queue endpoint', () => {
    partyService.currentPartyId = 'party-1';

    service.getQueue().subscribe();

    const req = httpMock.expectOne('/api/party/party-1/track/queue');
    expect(req.request.method).toBe('GET');
    req.flush({ queue: [] });
  });

  it('toggleVote posts uri and deviceId to the vote endpoint', () => {
    partyService.currentPartyId = 'party-1';

    service.toggleVote('spotify:track:abc', 'device-1').subscribe();

    const req = httpMock.expectOne('/api/party/party-1/track/vote');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ uri: 'spotify:track:abc', deviceId: 'device-1' });
    req.flush({ liked: true, likeCount: 1 });
  });

  it('toggleVote returns EMPTY when there is no active party', (done) => {
    spyOn(console, 'warn');

    service.toggleVote('spotify:track:abc', 'device-1').subscribe({ complete: () => done() });

    httpMock.expectNone(() => true);
    expect(console.warn).toHaveBeenCalled();
  });

  /*
   * initPlayer on the TV page: fetches the host's token, creates the SDK player and, on the TV,
   * registers it as the party's playback device. The real SDK is replaced by FakePlayer.
   */
  describe('initPlayer on /startpage', () => {
    /** Stand-in for Spotify.Player: records listeners so tests can fire SDK events. */
    class FakePlayer {
      static instances: FakePlayer[] = [];
      listeners: Record<string, (arg: any) => void> = {};
      connect = jasmine.createSpy('connect').and.resolveTo(true);
      disconnect = jasmine.createSpy('disconnect').and.resolveTo(undefined);
      constructor(public options: any) { FakePlayer.instances.push(this); }
      addListener(event: string, cb: (arg: any) => void) { this.listeners[event] = cb; }
    }

    const originalPath = window.location.pathname + window.location.search;

    beforeEach(() => {
      FakePlayer.instances = [];
      (window as any).Spotify = { Player: FakePlayer };
      spyOn(service as any, 'loadSpotifySDK').and.resolveTo(undefined);
      spyOn(console, 'error');
      spyOn(console, 'warn');
      history.replaceState(null, '', '/startpage');
      partyService.currentPartyId = 'party-1';
    });

    afterEach(() => {
      history.replaceState(null, '', originalPath);
      delete (window as any).Spotify;
    });

    /** Starts initPlayer and answers its token request. */
    async function init(register: boolean, token = 'access-token'): Promise<void> {
      const running = service.initPlayer(register);
      httpMock.expectOne('/api/party/party-1/spotify/token').flush(token);
      await running;
    }

    it('creates and connects the player with the host token', async () => {
      await init(false);

      expect(FakePlayer.instances.length).toBe(1);
      expect(FakePlayer.instances[0].options.name).toBe('Web Player MusicVoting');
      expect(FakePlayer.instances[0].connect).toHaveBeenCalled();
    });

    it('does not create a player without a token (host not logged in)', async () => {
      await init(false, '');

      expect(FakePlayer.instances.length).toBe(0);
    });

    it('does nothing without an active party', async () => {
      partyService.currentPartyId = null;

      await service.initPlayer(true);

      httpMock.expectNone(() => true);
      expect(FakePlayer.instances.length).toBe(0);
    });

    it('on the TV registers the SDK device id as playback device when the player is ready', async () => {
      await init(true);

      FakePlayer.instances[0].listeners['ready']({ device_id: 'device-42' });

      const req = httpMock.expectOne('/api/party/party-1/spotify/deviceId');
      expect(req.request.method).toBe('PUT');
      expect(req.request.body).toBe('device-42');
      expect(req.request.headers.get('Content-Type')).toBe('text/plain');
      req.flush({});
    });

    it('elsewhere does not register the device, so the TV keeps playback', async () => {
      await init(false);

      FakePlayer.instances[0].listeners['ready']({ device_id: 'device-42' });

      httpMock.expectNone('/api/party/party-1/spotify/deviceId');
    });

    it('forwards player state changes and ignores empty states', async () => {
      const states: any[] = [];
      service.getPlayerStatus().subscribe(s => states.push(s));
      await init(false);

      FakePlayer.instances[0].listeners['player_state_changed'](null);
      FakePlayer.instances[0].listeners['player_state_changed']({ paused: false, position: 1 });

      expect(states).toEqual([{ paused: false, position: 1 }]);
    });

    it('flags an account without Premium (account_error)', async () => {
      await init(false);
      expect(service.accountError()).toBeFalse();

      FakePlayer.instances[0].listeners['account_error']({ message: 'Premium required' });

      expect(service.accountError()).toBeTrue();
    });

    it('replaces a previous player instead of keeping two devices', async () => {
      await init(false);
      await init(false);

      expect(FakePlayer.instances.length).toBe(2);
      expect(FakePlayer.instances[0].disconnect).toHaveBeenCalled();
    });

    it('ignores a second call while the first one is still connecting', async () => {
      const first = service.initPlayer(false);
      await service.initPlayer(false);

      const reqs = httpMock.match('/api/party/party-1/spotify/token');
      expect(reqs.length).toBe(1);
      reqs[0].flush('access-token');
      await first;
      expect(FakePlayer.instances.length).toBe(1);
    });

    it('asks the backend for a fresh token whenever the SDK needs one', async () => {
      await init(false);
      const cb = jasmine.createSpy('cb');

      FakePlayer.instances[0].options.getOAuthToken(cb);
      httpMock.expectOne('/api/party/party-1/spotify/token').flush('fresh-token');

      expect(cb).toHaveBeenCalledWith('fresh-token');
    });
  });
});
