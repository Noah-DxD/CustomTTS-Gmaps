package app.morphe.extension.maps.m1;

import java.util.concurrent.ConcurrentHashMap;

/** Route-independent, provider-scoped clips for a bounded stationary test. */
final class DepartureCache<T> {
    private final long leaseMs;
    private final ConcurrentHashMap<String,T> clips = new ConcurrentHashMap<>();
    private volatile long validUntil;
    private volatile String scope = "";

    DepartureCache(long leaseMs) {
        this.leaseMs = leaseMs;
    }

    synchronized boolean refresh(String next, long now) {
        if (next == null || next.isEmpty() || !next.equals(scope)) {
            validUntil = 0;
            clips.clear();
            scope = next == null ? "" : next;
        }
        if (scope.isEmpty()) return false;
        validUntil = now + leaseMs;
        return true;
    }

    synchronized boolean publish(String expected, String raw, T clip, long now) {
        if (scope.isEmpty() || !scope.equals(expected) || now >= validUntil) return false;
        clips.put(raw, clip);
        return true;
    }

    T get(String raw, long now) {
        T value = clips.get(raw);
        return now < validUntil && clips.get(raw) == value ? value : null;
    }

    void retain(java.util.Set<String> keys) { clips.keySet().retainAll(keys); }

    java.util.Collection<T> values() { return clips.values(); }

    boolean live(long now) { return now < validUntil; }

    void discard(String raw, T clip) {
        clips.remove(raw, clip);
    }
}
