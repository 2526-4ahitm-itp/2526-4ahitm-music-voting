package at.htl.endpoints;

import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.subscription.MultiEmitter;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-memory hub for server-sent events: every open {@code /api/spotify/events} connection
 * subscribes, and services publish here. Not persisted; a client that reconnects reloads its
 * state instead of replaying events.
 */
@ApplicationScoped
public class LoginEventBus {

    private final List<MultiEmitter<? super LoginEvent>> emitters = new CopyOnWriteArrayList<>();

    /**
     * Sends the event to every open connection. A broken connection must not stop the others,
     * so its error is ignored; it is removed when it terminates.
     */
    public void emit(LoginEvent event) {
        for (var emitter : emitters) {
            try {
                emitter.emit(event);
            } catch (Exception ignored) {
            }
        }
    }

    /** A new stream for one SSE connection; it unsubscribes itself when the client disconnects. */
    public Multi<LoginEvent> stream() {
        return Multi.createFrom().emitter(emitter -> {
            emitters.add(emitter);
            emitter.onTermination(() -> emitters.remove(emitter));
        });
    }
}
