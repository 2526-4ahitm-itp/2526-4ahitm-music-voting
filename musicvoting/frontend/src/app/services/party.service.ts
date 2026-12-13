import { Injectable, PLATFORM_ID, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { BehaviorSubject, Observable, map, tap } from 'rxjs';
import { isPlatformBrowser } from '@angular/common';

/** Answer of `POST /api/party`. `hostPin` is the host's key for all host-only requests. */
export interface CreatePartyResponse {
  id: string;
  pin: string;
  hostPin: string;
  joinUrl: string;
}

export interface PartyDetailsResponse {
  id: string;
  pin: string;
  hostPin?: string;
  /** 'spotify' or 'local' (change add-local-folder-provider). */
  provider?: string;
}

/** Answer when the host opens the party on another device with the host PIN. */
export interface HostJoinResponse {
  id: string;
  guestPin: string;
}

/** One of the host's own Spotify playlists, for choosing the default playlist. */
export interface HostPlaylist {
  id: string;
  name: string;
  trackCount: number;
  imageUrl: string | null;
}

/** Kind of a party blocklist entry: a word (whole-word match), an artist (Spotify ID) or a song (track URI). */
export type BlocklistKind = 'WORD' | 'ARTIST' | 'TRACK';

/** A stored blocklist entry. `label`/`imageUrl` are only for display (artist or song name). */
export interface BlocklistEntry {
  id: string;
  kind: BlocklistKind;
  value: string;
  label: string | null;
  imageUrl: string | null;
}

/** What the blocklist page sends to add an entry. */
export interface NewBlocklistEntry {
  kind: BlocklistKind;
  value: string;
  label?: string | null;
  imageUrl?: string | null;
}

/** Artist hit of the blocklist page's artist search. */
export interface ArtistSearchResult {
  id: string;
  name: string;
  imageUrl: string | null;
}

/**
 * The party this browser belongs to, and the party-level API calls.
 *
 * Party id, guest PIN, host PIN and provider are kept in localStorage, so a reload or a new tab
 * stays in the party. A stored host PIN makes this device the host's: the HTTP interceptor sends
 * it with every request.
 */
@Injectable({ providedIn: 'root' })
export class PartyService {
  private readonly ID_KEY        = 'mv_party_id';
  private readonly PIN_KEY       = 'mv_party_pin';
  private readonly HOST_PIN_KEY  = 'mv_party_host_pin';
  private readonly DEVICE_ID_KEY = 'mv_device_id';
  private readonly PROVIDER_KEY  = 'mv_party_provider';

  private http       = inject(HttpClient);
  private platformId = inject(PLATFORM_ID);

  readonly partyId$ = new BehaviorSubject<string | null>(this.readStorage(this.ID_KEY));
  readonly pin$     = new BehaviorSubject<string | null>(this.readStorage(this.PIN_KEY));
  readonly hostPin$ = new BehaviorSubject<string | null>(this.readStorage(this.HOST_PIN_KEY));
  /** 'spotify' or 'local' (change add-local-folder-provider); null until known. */
  readonly provider$ = new BehaviorSubject<string | null>(this.readStorage(this.PROVIDER_KEY));

  get currentPartyId(): string | null { return this.partyId$.getValue(); }
  get currentPin(): string | null     { return this.pin$.getValue(); }
  get currentHostPin(): string | null { return this.hostPin$.getValue(); }

  /**
   * Persistent anonymous guest id (voting spec "Persistent Device Identity"). Kept in
   * localStorage and a cookie, so it survives when one of them is cleared; it identifies the
   * guest for likes and the add limit.
   */
  get deviceId(): string {
    let id = this.readStorage(this.DEVICE_ID_KEY) ?? this.readCookie(this.DEVICE_ID_KEY);
    if (!id) {
      id = crypto.randomUUID();
    }
    this.writeStorage(this.DEVICE_ID_KEY, id);
    this.writeCookie(this.DEVICE_ID_KEY, id);
    return id;
  }

  setCurrentPartyId(id: string): void {
    this.partyId$.next(id);
    this.writeStorage(this.ID_KEY, id);
  }

  /** Creates a party (`'spotify'` or `'local'`) and makes this device the host of it. */
  createParty(provider: string): Observable<CreatePartyResponse> {
    return this.http.post<CreatePartyResponse>('/api/party', { provider }).pipe(
      tap(res => {
        this.partyId$.next(res.id);
        this.pin$.next(res.pin);
        this.hostPin$.next(res.hostPin);
        this.writeStorage(this.ID_KEY, res.id);
        this.writeStorage(this.PIN_KEY, res.pin);
        this.writeStorage(this.HOST_PIN_KEY, res.hostPin);
        this.setProvider(provider);
      })
    );
  }

  private setProvider(provider: string | null | undefined): void {
    if (!provider) return;
    this.provider$.next(provider);
    this.writeStorage(this.PROVIDER_KEY, provider);
  }

  /** Guest join with the 5-digit PIN; stores the party on success (404 for an unknown PIN). */
  resolvePin(pin: string): Observable<{ id: string }> {
    return this.http.get<{ id: string }>(`/api/party/join/${pin}`).pipe(
      tap(res => {
        this.partyId$.next(res.id);
        this.pin$.next(pin);
        this.writeStorage(this.ID_KEY, res.id);
        this.writeStorage(this.PIN_KEY, pin);
      })
    );
  }

  /**
   * Host opens the party on this device with the host PIN; stores party, guest PIN and host PIN.
   */
  resolveHostPin(hostPin: string): Observable<HostJoinResponse> {
    return this.http.get<HostJoinResponse>(`/api/party/host-join/${hostPin}`).pipe(
      tap(res => {
        this.partyId$.next(res.id);
        this.pin$.next(res.guestPin);
        this.hostPin$.next(hostPin);
        this.writeStorage(this.ID_KEY, res.id);
        this.writeStorage(this.PIN_KEY, res.guestPin);
        this.writeStorage(this.HOST_PIN_KEY, hostPin);
      })
    );
  }

  /**
   * Loads the party and refreshes the stored PIN and provider (TV and host pages need it).
   */
  getParty(id: string): Observable<PartyDetailsResponse> {
    return this.http.get<PartyDetailsResponse>(`/api/party/${id}`).pipe(
      tap(res => {
        this.pin$.next(res.pin);
        this.writeStorage(this.PIN_KEY, res.pin);
        this.setProvider(res.provider);
        if (res.hostPin) {
          this.hostPin$.next(res.hostPin);
          this.writeStorage(this.HOST_PIN_KEY, res.hostPin);
        }
      })
    );
  }

  getPlaylists(id: string): Observable<HostPlaylist[]> {
    return this.http
      .get<{ playlists: HostPlaylist[] }>(`/api/party/${id}/spotify/playlists`)
      .pipe(map(res => res.playlists ?? []));
  }

  setDefaultPlaylist(id: string, playlistId: string | null): Observable<{ defaultPlaylistId: string }> {
    return this.http.put<{ defaultPlaylistId: string }>(`/api/party/${id}/default-playlist`, { playlistId });
  }

  // --- Party blocklist (host-only; the Authorization header comes from hostAuthInterceptor) ---

  getBlocklist(id: string): Observable<BlocklistEntry[]> {
    return this.http.get<BlocklistEntry[]>(`/api/party/${id}/blocklist`);
  }

  /** Adding an entry that already exists returns the existing one (HTTP 200), so callers need no pre-check. */
  addBlocklistEntry(id: string, entry: NewBlocklistEntry): Observable<BlocklistEntry> {
    return this.http.post<BlocklistEntry>(`/api/party/${id}/blocklist`, entry);
  }

  removeBlocklistEntry(id: string, entryId: string): Observable<void> {
    return this.http.delete<void>(`/api/party/${id}/blocklist/${entryId}`);
  }

  searchArtists(id: string, query: string): Observable<ArtistSearchResult[]> {
    return this.http.get<ArtistSearchResult[]>(
      `/api/party/${id}/blocklist/artists?q=${encodeURIComponent(query)}`
    );
  }

  /** Host only: ends the party for everyone and forgets it on this device. */
  endParty(id: string): Observable<void> {
    return this.http.delete<void>(`/api/party/${id}`).pipe(
      tap(() => this.clearParty())
    );
  }

  /** Forgets the party on this device (after it ended or the guest left). The `deviceId` stays. */
  clearParty(): void {
    this.partyId$.next(null);
    this.pin$.next(null);
    this.hostPin$.next(null);
    this.provider$.next(null);
    this.removeStorage(this.ID_KEY);
    this.removeStorage(this.PIN_KEY);
    this.removeStorage(this.HOST_PIN_KEY);
    this.removeStorage(this.PROVIDER_KEY);
  }

  private readCookie(key: string): string | null {
    if (!isPlatformBrowser(this.platformId)) return null;
    try {
      const match = document.cookie.split('; ').find(c => c.startsWith(key + '='));
      return match ? decodeURIComponent(match.split('=')[1]) : null;
    } catch { return null; }
  }

  private writeCookie(key: string, value: string): void {
    if (!isPlatformBrowser(this.platformId)) return;
    try {
      const maxAge = 365 * 24 * 60 * 60; // 1 year
      document.cookie = `${key}=${encodeURIComponent(value)}; max-age=${maxAge}; path=/; SameSite=Strict`;
    } catch { /* ignore */ }
  }

  private readStorage(key: string): string | null {
    if (!isPlatformBrowser(this.platformId)) return null;
    try { return localStorage.getItem(key); } catch { return null; }
  }

  private writeStorage(key: string, value: string): void {
    if (!isPlatformBrowser(this.platformId)) return;
    try { localStorage.setItem(key, value); } catch { /* ignore */ }
  }

  private removeStorage(key: string): void {
    if (!isPlatformBrowser(this.platformId)) return;
    try { localStorage.removeItem(key); } catch { /* ignore */ }
  }
}
