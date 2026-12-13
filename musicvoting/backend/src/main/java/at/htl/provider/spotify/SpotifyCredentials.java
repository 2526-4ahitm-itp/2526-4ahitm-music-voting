package at.htl.provider.spotify;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Spotify login state of one party, kept in memory: access and refresh token, the TV player's
 * device id and the last known playback state. Atomic references, because the SSE, scheduler
 * and request threads read and update them concurrently. Only the refresh token is also stored
 * in the database, so the host stays logged in after a backend restart.
 */
public class SpotifyCredentials {

    private final AtomicReference<String> token = new AtomicReference<>("");
    private final AtomicReference<String> refreshToken = new AtomicReference<>("");
    private final AtomicReference<Instant> expiresAt = new AtomicReference<>(null);
    private final AtomicReference<String> deviceId = new AtomicReference<>("");
    private final AtomicReference<String> iosInstallationId = new AtomicReference<>("");
    private final AtomicReference<String> lastPlaybackUri = new AtomicReference<>("");
    private final AtomicReference<Boolean> lastPlaybackActive = new AtomicReference<>(false);

    public String getToken() {
        return token.get();
    }

    public void setToken(String newToken) {
        token.set(newToken == null ? "" : newToken);
    }

    public String getRefreshToken() {
        return refreshToken.get();
    }

    public void setRefreshToken(String newRefreshToken) {
        refreshToken.set(newRefreshToken == null ? "" : newRefreshToken);
    }

    public Instant getExpiresAt() {
        return expiresAt.get();
    }

    public void setExpiresAt(Instant instant) {
        expiresAt.set(instant);
    }

    public String getDeviceId() {
        return deviceId.get();
    }

    public void setDeviceId(String newDeviceId) {
        deviceId.set(newDeviceId == null ? "" : newDeviceId);
    }

    public String getIosInstallationId() {
        return iosInstallationId.get();
    }

    public void setIosInstallationId(String newIosInstallationId) {
        iosInstallationId.set(newIosInstallationId == null ? "" : newIosInstallationId);
    }

    public String getLastPlaybackUri() {
        return lastPlaybackUri.get();
    }

    public void setLastPlaybackUri(String newLastPlaybackUri) {
        lastPlaybackUri.set(newLastPlaybackUri == null ? "" : newLastPlaybackUri);
    }

    public Boolean getLastPlaybackActive() {
        return lastPlaybackActive.get();
    }

    public void setLastPlaybackActive(Boolean newLastPlaybackActive) {
        lastPlaybackActive.set(Boolean.TRUE.equals(newLastPlaybackActive));
    }
}
