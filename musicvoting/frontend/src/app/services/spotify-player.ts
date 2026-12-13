import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Observable, lastValueFrom, Subject, EMPTY, tap } from 'rxjs';
import { Injectable, signal } from '@angular/core';
import { PartyService } from './party.service';

declare var Spotify: any;

/**
 * Spotify Web Playback SDK on the TV page, plus a few queue calls the pages share.
 *
 * Only `/startpage` creates the SDK player; on any other page it would register this browser as
 * a Spotify device and take playback away from the TV.
 */
@Injectable({ providedIn: 'root' })
export class SpotifyWebPlayerService {
  private player: any;
  private token: string | null = null;
  private isConnecting = false;

  private playerStateSubject = new Subject<any>();

  /**
   * True once the Web Playback SDK reported `account_error` (Spotify account without
   * Premium). The TV page shows it instead of failing silently (provider spec
   * "Spotify Provider Requires Premium Host Account").
   */
  readonly accountError = signal(false);
  private queueUpdatedSubject = new Subject<void>();

  constructor(private http: HttpClient, private partyService: PartyService) {}

  /** State changes of the SDK player (track, position, paused). */
  getPlayerStatus(): Observable<any> {
    return this.playerStateSubject.asObservable();
  }

  /**
   * Liefert den aktuellen Wiedergabe-Zustand direkt aus dem Web Playback SDK.
   * Enthält die echte `position` und `duration` (ms) des aktuellen Tracks.
   * Gibt null zurück, wenn kein Player verbunden oder dieses Gerät nicht aktiv ist.
   */
  async getCurrentState(): Promise<any> {
    if (!this.player) return null;
    try {
      return await this.player.getCurrentState();
    } catch (error) {
      console.warn('getCurrentState fehlgeschlagen:', error);
      return null;
    }
  }

  /**
   * Fires after this browser added a song, so its own queue view reloads without waiting for SSE.
   */
  getQueueUpdates(): Observable<void> {
    return this.queueUpdatedSubject.asObservable();
  }

  /**
   * Loads the SDK and connects the player with the host's token.
   *
   * @param registerPlaybackDevice true on the TV: send the device id to the backend, so playback
   *                               goes to this browser
   */
  async initPlayer(registerPlaybackDevice: boolean = false) {
    // Only initialize the Web Playback SDK on /startpage to prevent stealing active device.
    try {
      const path = typeof window !== 'undefined' ? window.location.pathname : '';
      if (!path.includes('/startpage') && path !== '/startpage') return;
    } catch {
      // ignore and proceed
    }

    const partyId = this.partyService.currentPartyId;
    if (!partyId) {
      console.warn('SpotifyWebPlayerService: keine aktive Party, initPlayer abgebrochen');
      return;
    }

    if (this.isConnecting) return;
    this.isConnecting = true;
    try {
      this.token = await lastValueFrom(
        this.http.get(`/api/party/${partyId}/spotify/token`, { responseType: 'text' })
      );

      if (!this.token) return;

      await this.loadSpotifySDK();
      await this.createAndConnectPlayer(partyId, registerPlaybackDevice);
    } catch (error) {
      console.error('Player Init fehlgeschlagen', error);
    } finally {
      this.isConnecting = false;
    }
  }

  private async createAndConnectPlayer(partyId: string, registerPlaybackDevice: boolean) {
    if (!(window as any).Spotify) {
      console.error('Spotify SDK ist nicht verfügbar.');
      return;
    }

    if (this.player) {
      try {
        await this.player.disconnect();
      } catch (error) {
        console.warn('Vorheriger Spotify Player konnte nicht getrennt werden:', error);
      }
      this.player = null;
    }

    this.player = new Spotify.Player({
      name: 'Web Player MusicVoting',
      // Das SDK fragt beim Verbinden und vor jedem Token-Ablauf (~60 min) erneut nach einem Token.
      // Deshalb hier jedes Mal frisch vom Backend holen statt den Start-Token zurückzugeben —
      // sonst verliert der Player nach einer Stunde die Berechtigung und die Musik bleibt stehen.
      getOAuthToken: (cb: (token: string) => void) => this.provideOAuthToken(partyId, cb),
      volume: 0.5
    });

    this.player.addListener('player_state_changed', (state: any) => {
      if (!state) return;
      this.playerStateSubject.next(state);
    });

    this.player.addListener('initialization_error', ({ message }: any) => {
      console.error('Spotify init error:', message);
    });
    this.player.addListener('authentication_error', ({ message }: any) => {
      console.error('Spotify auth error:', message);
    });
    this.player.addListener('account_error', ({ message }: any) => {
      console.error('Spotify account error:', message);
      this.accountError.set(true);
    });
    this.player.addListener('playback_error', ({ message }: any) => {
      console.error('Spotify playback error:', message);
    });

    this.player.addListener('ready', ({ device_id }: any) => {
      if (!registerPlaybackDevice) return;

      this.http.put(`/api/party/${partyId}/spotify/deviceId`, device_id, {
        headers: new HttpHeaders({ 'Content-Type': 'text/plain' })
      }).subscribe({
        error: (err) => console.error('Fehler beim Senden der Device ID:', err)
      });
    });

    this.player.addListener('not_ready', ({ device_id }: any) => {
      console.warn('Spotify device not ready:', device_id);
    });

    await this.player.connect();
  }

  /**
   * Beantwortet eine Token-Anfrage des Spotify SDK mit einem aktuellen Access-Token.
   *
   * Der Token wird bei jedem Aufruf vom Backend geholt, weil nur das Backend den Refresh-Token
   * kennt und abgelaufene Tokens dort erneuert werden (`/spotify/token`). Schlägt die Anfrage fehl
   * oder kommt ein leerer Token zurück, bekommt das SDK den zuletzt bekannten Token — der Callback
   * muss immer aufgerufen werden, sonst wartet das SDK ewig.
   */
  provideOAuthToken(partyId: string, cb: (token: string) => void): void {
    this.http.get(`/api/party/${partyId}/spotify/token`, { responseType: 'text' }).subscribe({
      next: (token) => {
        if (token) {
          this.token = token;
        }
        cb(this.token ?? '');
      },
      error: (err) => {
        console.warn('Spotify-Token konnte nicht erneuert werden, verwende den letzten Token:', err);
        cb(this.token ?? '');
      },
    });
  }

  private loadSpotifySDK(): Promise<void> {
    return new Promise((resolve) => {
      if ((window as any).Spotify) {
        resolve();
        return;
      }

      if (document.getElementById('spotify-sdk')) {
        (window as any).onSpotifyWebPlaybackSDKReady = () => resolve();
        return;
      }

      const script = document.createElement('script');
      script.id = 'spotify-sdk';
      script.src = 'https://sdk.scdn.co/spotify-player.js';
      (window as any).onSpotifyWebPlaybackSDKReady = () => resolve();
      document.body.appendChild(script);
    });
  }

  /** Pauses and disconnects the player, so no music keeps playing after the party ended. */
  async disconnectPlayer(): Promise<void> {
    if (this.player) {
      try {
        await this.player.pause();
        await this.player.disconnect();
      } catch (error) {
        console.warn('Player konnte nicht getrennt werden:', error);
      }
      this.player = null;
    }
  }

  /** Starts the host's Spotify login for the current party (full page redirect). */
  login() {
    const id = this.partyService.currentPartyId;
    if (!id) {
      console.warn('SpotifyWebPlayerService: keine aktive Party für Login');
      return;
    }
    window.location.href = `/api/party/${id}/spotify/login?source=web`;
  }

  /**
   * Adds a song to the queue. The persistent deviceId identifies the guest for the backend's
   * limit of 20 songs per minute (guest spec "Guest Add Limit per Minute"); on the host's device
   * the host PIN header (interceptor) exempts the request. A 429 carries the German message
   * "Zu viele Anfragen — bitte kurz warten.", which the pages show like other backend errors.
   */
  addToPlaylist(uri: string): Observable<any> {
    const id = this.partyService.currentPartyId;
    if (!id) { console.warn('addToPlaylist: keine aktive Party'); return EMPTY; }
    const deviceId = this.partyService.deviceId;
    const params = deviceId ? `?deviceId=${encodeURIComponent(deviceId)}` : '';
    return this.http.post(`/api/party/${id}/track/addToPlaylist${params}`, [uri]).pipe(
      tap(() => this.queueUpdatedSubject.next())
    );
  }

  /** The queue; with the guest's `deviceId` each song also says whether this guest liked it. */
  getQueue(deviceId?: string): Observable<any> {
    const id = this.partyService.currentPartyId;
    if (!id) { console.warn('getQueue: keine aktive Party'); return EMPTY; }
    const params = deviceId ? `?deviceId=${encodeURIComponent(deviceId)}` : '';
    return this.http.get<any>(`/api/party/${id}/track/queue${params}`);
  }

  /** Likes a song for this guest, or takes the like back. */
  toggleVote(uri: string, deviceId: string): Observable<any> {
    const id = this.partyService.currentPartyId;
    if (!id) { console.warn('toggleVote: keine aktive Party'); return EMPTY; }
    return this.http.post<any>(`/api/party/${id}/track/vote`, { uri, deviceId });
  }

  playTrack(uri: string) {
    const id = this.partyService.currentPartyId;
    if (!id) { console.warn('playTrack: keine aktive Party'); return; }
    return this.http.put(`/api/party/${id}/track/play`, { uri }).subscribe();
  }
}
