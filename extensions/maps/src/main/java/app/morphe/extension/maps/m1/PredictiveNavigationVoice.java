package app.morphe.extension.maps.m1;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.EOFException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Phase 9 Maps-side bridge. It never synthesizes audio: upcoming bncc sentences are
 * submitted asynchronously to AniTTS, ready PCM is staged as ephemeral native WAV
 * handoff files, and bmyj.a(bncc) receives a native player only on an exact ready hit.
 */
public final class PredictiveNavigationVoice {
    private static final String TAG = "PredictiveNav";
    private static final String ANITTS_PACKAGE = "dev.animetts";
    private static final String AUTHORITY = "dev.animetts.predictive";
    private static final String VOICE_PREFS = "settings_preference";
    private static final String VOICE_OPTION = "voice_option";
    private static final int SPEED = 100;
    private static final int MAX_ITEMS = 32;
    private static final long MAX_AGE_MS = 60_000L;

    private static final AtomicLong GENERATION = new AtomicLong(1L);
    private static final AtomicLong SEQUENCE = new AtomicLong();
    private static final ThreadLocal<Integer> UPCOMING_DISTANCE = ThreadLocal.withInitial(() -> -1);
    private static final ConcurrentHashMap<String, ReadyClip> READY = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> LOG_LIMITS = new ConcurrentHashMap<>();
    private static final Object POLL_LOCK = new Object();
    private static final ExecutorService CONTROL = Executors.newSingleThreadExecutor(r -> daemon(r, "maps-predictive-control"));
    private static final ExecutorService LOGS = Executors.newSingleThreadExecutor(r -> daemon(r, "maps-predictive-log"));
    private static final ScheduledExecutorService POLL = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "maps-predictive-poll"));
    private static final AtomicBoolean POLL_LOGGED = new AtomicBoolean();

    private static volatile Context appContext;
    private static volatile ActivePlan activePlan;
    private static volatile String activeScopeId = "";
    private static volatile ScheduledFuture<?> pollFuture;
    private static volatile boolean playerErrorLogged;

    private PredictiveNavigationVoice() { }
// Only read native playback state. Do not replace Maps listeners or call the provider on the player thread.
    private static final java.util.Map<String, Boolean> RETIRED =
        java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<String, Boolean>() {
            protected boolean removeEldestEntry(java.util.Map.Entry<String, Boolean> e) { return size() > 256; }
        });
    private static volatile long planLease;

    private static boolean usable(ReadyClip clip, long now) {
        return clip != null && (clip.token == null ||
            (now + 1000L < clip.expiresAt && !RETIRED.containsKey(clip.token)));
    }

    private static final long RENEW_MS = 60_000L;

    /** Usable, and not so close to its end that it should be asked for again. */
    private static boolean fresh(ReadyClip clip, long now) {
        return usable(clip, now) &&
            (clip.token == null || now < clip.askAgainAt || now + RENEW_MS < clip.expiresAt);
    }

    /** The provider answered with the offer we already hold. Take over its new end and keep the file. */
    private static boolean keep(ActivePlan plan, Item item, String benchScope, RouteSession early, String token, long expiresAt) {
        if (token == null) return false;
        long now = SystemClock.elapsedRealtime();
        ReadyClip clip = early != null ? early.cache.get(item.text, now)
            : benchScope != null ? DEPARTURES.get(item.text, now) : READY.get(item.text);
        if (clip == null || !token.equals(clip.token) || clip.generation != plan.generation || !clip.file.isFile()) return false;
        boolean longer = expiresAt > clip.expiresAt;
        if (longer) clip.expiresAt = expiresAt;
        // A provider that does not extend offers is asked now and then, not on every tick.
        clip.askAgainAt = now + 10_000L;
        logAsync("clip_renewed", row -> row.put("id", item.id).put("generation", plan.generation).put("longer", longer));
        return true;
    }

    private static boolean routeLoading(long now) {
        RouteSession session = routeSession;
        return session != null && session.current() && session.passes == 0 && now - session.started < 30_000L;
    }

    private static Set<String> unused = java.util.Collections.emptySet();

    /** Log thread only. A file goes when two rounds in a row found no clip that points at it. */
    private static void sweep(Context context) {
        File[] folders = new File(context.getCacheDir(), "predictive-navigation").listFiles();
        if (folders == null) return;
        List<File> found = new ArrayList<>();
        for (File folder : folders) {
            File[] files = folder.listFiles();
            if (files == null) continue;
            if (files.length == 0) found.add(folder);
            found.addAll(java.util.Arrays.asList(files));
        }
        Set<String> used = new HashSet<>();
        for (ReadyClip clip : READY.values()) used.add(clip.file.getPath());
        for (ReadyClip clip : DEPARTURES.values()) used.add(clip.file.getPath());
        RouteSession session = routeSession;
        if (session != null) for (ReadyClip clip : session.cache.values()) used.add(clip.file.getPath());
        Set<String> next = new HashSet<>();
        int removed = 0;
        for (File file : found) {
            if (used.contains(file.getPath())) continue;
            // Also leave alone what was written again after the listing above.
            if (unused.contains(file.getPath()) && System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS) {
                if (file.delete()) removed++;
            } else next.add(file.getPath());
        }
        unused = next;
        if (removed > 0) {
            int count = removed;
            logAsync("clips_removed", row -> row.put("count", count));
        }
    }

    private static List<String> departureTexts() {
        List<String> texts = new ArrayList<>(30);
        // A short first leg can skip the compass and request both turns together.
        // Each pair is an exact key. Never assemble or substitute individual clips.
        String[] tails = {"","、続いて 左方向です","、続いて 右方向です"};
        for (String turn : new String[]{"左方向です","右方向です"}) {
            for (String tail : tails) texts.add(turn + tail);
        }
        for (String compass : new String[]{"北","北東","東","南東","南","南西","西","北西"}) {
            for (String tail : tails) texts.add(compass + "に進みます" + tail);
        }
        return texts;
    }

    private static void prime(Context context) {
        Bundle state = providerCall(context, "scope", null);
        if (state == null || !state.getBoolean("indexed") || !explicitJapanese(context)) return;
        List<Item> items = new ArrayList<>();
        for (String raw : departureTexts()) {
            items.add(new Item(hash(raw).substring(0, 16), raw, items.size(), "DEPARTURE"));
        }
        long now = SystemClock.elapsedRealtime();
        refreshDepartures(context, null, new ActivePlan(0L, 0L, -1, now, items), now + BENCH_MS, false);
    }

    // Some releases return a native player, others a wrapper with one directly owned MediaPlayer.
    // Unknown or ambiguous layouts are deliberately unacknowledged.
    private static android.media.MediaPlayer media(Object owner) {
        if (owner instanceof android.media.MediaPlayer) return (android.media.MediaPlayer) owner;
        android.media.MediaPlayer found = null;
        try {
            for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) ||
                        !android.media.MediaPlayer.class.isAssignableFrom(f.getType())) continue;
                    f.setAccessible(true);
                    android.media.MediaPlayer p = (android.media.MediaPlayer) f.get(owner);
                    if (found != null && p != null && found != p) return null;
                    if (p != null) found = p;
                }
            }
        } catch (Exception ignored) { return null; }
        return found;
    }

    private static boolean validSelection(long generation, String raw, ReadyClip clip) {
        long now = SystemClock.elapsedRealtime();
        if (generation != GENERATION.get() || !usable(clip, now) || !explicitJapanese(appContext)) return false;
        RouteSession route = routeSession;
        return (planLease > now && READY.get(raw) == clip && clip.scope.equals(activeScopeId))
            || DEPARTURES.get(raw, now) == clip || (route != null && route.get(raw, now) == clip);
    }

    private static final java.util.concurrent.atomic.AtomicLong WATCH_IDS =
        new java.util.concurrent.atomic.AtomicLong();

    private static void unconfirmed(long generation, long watch, long start, String reason) {
        long elapsed = SystemClock.elapsedRealtime() - start;
        logAsync("playback_unconfirmed", row -> row.put("generation", generation)
            .put("watch", watch).put("elapsedMs", elapsed).put("reason", reason));
    }

    private static void watch(Object owner, long generation, String raw, ReadyClip clip) {
        if (clip.token == null) return;
        long watch = WATCH_IDS.incrementAndGet();
        long start = SystemClock.elapsedRealtime();
        logAsync("playback_observer", row -> row.put("generation", generation).put("watch", watch));
        java.lang.ref.WeakReference<Object> ref = new java.lang.ref.WeakReference<>(owner);
        // Keep polling on the creating looper. Selection alone, a paused player or release consumes nothing.
        android.os.Looper loop = android.os.Looper.myLooper();
        android.os.Handler handler = new android.os.Handler(loop != null ? loop : android.os.Looper.getMainLooper());
        boolean scheduled = handler.postDelayed(new Runnable() {
            int position = -1;
            boolean found, started;
            private void stop(String reason) { unconfirmed(generation, watch, start, reason); }
            public void run() {
                Object current = ref.get();
                if (current == null) { stop("collected"); return; }
                if (SystemClock.elapsedRealtime() - start >= 8000L) {
                    stop(!found ? "unobserved" : started ? "no_progress" : "not_started");
                    return;
                }
                if (!validSelection(generation, raw, clip)) { stop("invalidated"); return; }
                try {
                    android.media.MediaPlayer nativePlayer = media(current);
                    found |= nativePlayer != null;
                    if (nativePlayer != null && nativePlayer.isPlaying()) {
                        started = true;
                        int next = nativePlayer.getCurrentPosition();
                        if (position >= 0 && next > position) {
                            long observed = SystemClock.elapsedRealtime() - start;
                            CONTROL.execute(() -> acknowledge(generation, raw, clip, watch, start, observed));
                            return;
                        }
                        position = next;
                    } else position = -1;
                } catch (IllegalStateException released) { stop("released"); return; }
                if (!handler.postDelayed(this, 40L)) stop("looper_closed");
            }
        }, 20L);
        if (!scheduled) unconfirmed(generation, watch, start, "looper_closed");
    }

    private static void acknowledge(long generation, String raw, ReadyClip clip, long watch,
                                    long start, long observed) {
        if (!validSelection(generation, raw, clip)) {
            unconfirmed(generation, watch, start, "invalidated"); return;
        }
        if (RETIRED.put(clip.token, true) != null) {
            unconfirmed(generation, watch, start, "duplicate"); return;
        }
        Context context = appContext;
        Bundle ack = new Bundle();
        ack.putString("text", raw);
        ack.putString("token", clip.token);
        ack.putString("scope", clip.scope);
        ack.putInt("speed", SPEED);
        Bundle result = providerCall(context, "played", ack);
        boolean accepted = result != null && result.getBoolean("ok");
        logAsync("playback_confirmed", row -> row.put("generation", generation).put("accepted", accepted)
            .put("watch", watch).put("observedMs", observed));
        // A plan, departure and lookahead can share one idempotent offer. Retire all copies.
        READY.computeIfPresent(raw, (key, cached) -> clip.token.equals(cached.token) ? null : cached);
        discardOffer(DEPARTURES, raw, clip.token);
        EARLY.execute(() -> {
            RouteSession r = routeSession;
            if (r != null && r.current()) {
                discardOffer(r.cache, raw, clip.token);
                r.passes = 0;
                r.retryAt = 0;
            }
        });
    }

    private static void discardOffer(DepartureCache<ReadyClip> cache, String raw, String token) {
        ReadyClip item = cache.get(raw, SystemClock.elapsedRealtime());
        if (item != null && token.equals(item.token)) cache.discard(raw, item);
    }

    // Only the active guider is used. Sibling routes and unselected previews have no authority.
    private static final ScheduledExecutorService EARLY = Executors.newSingleThreadScheduledExecutor(
        r -> daemon(r, "maps-route-prefetch"));
    private static volatile RouteSession routeSession;

    private static final class RouteSession {
        final long generation;
        final long started;
        final long until;
        final List<?> definitions;
        final File marker;
        final DepartureCache<ReadyClip> cache = new DepartureCache<>(2100L);
        volatile Set<String> keys = java.util.Collections.emptySet();
        int first = -1;
        Object alternative;
        String scope = "";
        long retryAt;
        int passes;
        boolean more;
        final Set<String> tried = new HashSet<>();

        RouteSession(long generation, long started, long until, List<?> definitions, File marker) {
            this.generation = generation;
            this.started = started;
            this.until = until;
            this.definitions = definitions;
            this.marker = marker;
        }

        boolean current() {
            return routeSession == this && GENERATION.get() == generation &&
                SystemClock.elapsedRealtime() < until;
        }

        ReadyClip get(String raw, long now) {
            return current() ? cache.get(raw, now) : null;
        }

        void advance(int step) {
            if (!current() || step <= first || step < 0 || step >= definitions.size()) return;
            RouteWindow window = new RouteWindow();
            int seen = 0;
            Object previous = null;
            for (int i = step; i < definitions.size() && i - step < RouteWindow.SCAN_LIMIT; i++) {
                Object definition = definitions.get(i);
                Object parent = field(definition, "h");
                if (parent == null) continue;
                if (parent != previous) {
                    if (++seen > RouteWindow.STEPS) break;
                    previous = parent;
                }
                offer(window, seen, definition, metres(parent));
            }
            if (!current()) return;
            first = step;
            keys = new java.util.LinkedHashSet<>(window.keys());
            tried.clear();
            passes = 0;
            retryAt = 0;
            cache.retain(keys);
            long now = SystemClock.elapsedRealtime();
            final Set<String> snapshot = keys;
            logAsync("route_window", row -> {
                row.put("generation", generation).put("at", now).put("offset", step)
                    .put("elapsed", now - started).put("definitions", definitions.size());
                JSONArray ids = new JSONArray();
                for (String text : snapshot) ids.put(hash(text).substring(0, 16));
                row.put("ids", ids);
            });
        }

        /** Everything Maps may say for this definition, taken from its own list. */
        private void offer(RouteWindow window, int maneuver, Object definition, int approach) {
            int found = 0;
            try {
                List<?> options = (List<?>) definition.getClass().getMethod("c").invoke(definition);
                for (Object option : options) {
                    Object source = field(option, "e");
                    if (source == null) continue;
                    java.lang.reflect.Method get = source.getClass().getMethod("vs");
                    get.setAccessible(true);
                    Object box = get.invoke(source);
                    Object spoken = box.getClass().getMethod("orElse", Object.class).invoke(box, new Object[]{null});
                    Object text = field(spoken, "a");
                    if (!(text instanceof String)) continue;
                    window.add(maneuver, (String) text, (Integer) field(option, "a"), (Integer) field(option, "b"),
                        options.size() == 1 || Boolean.TRUE.equals(field(option, "c")), approach);
                    found++;
                }
            } catch (Exception e) {
                logRateLimited("route_sentences_error", e.getClass().getSimpleName());
            }
            if (found == 0) window.add(maneuver, invokeString(definition, "b"), Integer.MAX_VALUE, 0, true, approach);
        }

        private int metres(Object step) {
            Object distance = field(step, "k");
            return distance instanceof Number ? ((Number) distance).intValue() : 0;
        }

        /** Right after Maps takes over an alternative it can still report the first step. Look again until it speaks. */
        void settle() {
            if (alternative == null) return;
            int step = position(alternative, definitions);
            if (step > first) advance(step);
        }

        void follow(Object definition) {
            if (definition == null || !current()) return;
            alternative = null;
            // Require object identity, never match successive turns by sentence.
            int from = Math.max(0, first);
            for (int i = from; i < definitions.size() && i - from < 512; i++) {
                if (definitions.get(i) == definition) {
                    if (i > first) advance(i);
                    return;
                }
            }
        }

        void tick(Context context) {
            if (!current() || (marker != null && !marker.isFile()) || !explicitJapanese(context)) {
                cache.refresh(null, 0);
                synchronized (PredictiveNavigationVoice.class) {
                    if (routeSession == this) routeSession = null;
                }
                return;
            }
            settle();
            more = false;
            try {
                long now = SystemClock.elapsedRealtime();
                Bundle state = providerCall(context, "scope", null);
                String next = state != null && state.getBoolean("ok") && state.getBoolean("ready")
                    ? state.getString("scope", "") : "";
                if (marker == null && (state == null || !state.getBoolean("indexed"))) next = "";
                if (!scope.equals(next)) {
                    scope = next;
                    tried.clear();
                    passes = 0;
                    retryAt = 0;
                }
                if (!cache.refresh(scope, now) || !current() || now < retryAt) return;
                if (passes >= 2) {
                    // A long motorway leg can outlive a ticket. Renew before it expires.
                    boolean expired = false;
                    for (String raw : keys) {
                        ReadyClip previous = cache.get(raw, now);
                        if (previous != null && !fresh(previous, now)) {
                            expired = true;
                            break;
                        }
                    }
                    if (!expired) return;
                    passes = 0;
                }
                int hits = 0;
                for (String raw : keys) {
                    if (!current()) return;
                    if (!fresh(cache.get(raw, SystemClock.elapsedRealtime()), SystemClock.elapsedRealtime()) && !tried.contains(raw)) {
                        if (!cache.live(SystemClock.elapsedRealtime() + 1000L)) {
                            more = true;
                            return;
                        }
                        fetch(context, raw);
                        if (cache.live(SystemClock.elapsedRealtime())) tried.add(raw);
                    }
                    if (cache.get(raw, SystemClock.elapsedRealtime()) != null) hits++;
                }
                tried.clear();
                final int count = hits;
                final long done = SystemClock.elapsedRealtime();
                final int attempt = ++passes;
                retryAt = done + 5000;
                logAsync("route_lookup", row -> row.put("generation", generation).put("ready", count)
                    .put("pass", attempt).put("elapsed", done - started).put("duration", done - now));
            } catch (Exception e) {
                cache.refresh(null, 0);
                scope = "";
                logRateLimited("route_lookup_error", e.getClass().getSimpleName());
            } finally {
                if (current()) EARLY.schedule(() -> tick(context), more ? 50L : 750L, TimeUnit.MILLISECONDS);
                else if (routeSession == this) EARLY.execute(() -> tick(context));
            }
        }

        void fetch(Context context, String raw) {
            Bundle request = new Bundle();
            request.putString("text", raw);
            request.putInt("speed", SPEED);
            request.putString("scope", scope);
            Bundle hit = providerCall(context, "lookup", request);
            if (hit == null || !hit.getBoolean("hit") || !scope.equals(hit.getString("scope")) ||
                !current() || hit.getString("uri") == null) return;
            Uri uri = Uri.parse(hit.getString("uri"));
            if (!"content".equals(uri.getScheme()) || !AUTHORITY.equals(uri.getAuthority())) return;
            Item item = new Item(hash(raw).substring(0, 16), raw, 0, "ROUTE");
            ActivePlan lookup = new ActivePlan(generation, -1, 0, started, java.util.Collections.singletonList(item));
            try {
                download(context, lookup, item, uri, hit.getInt("rate"), hit.getLong("bytes"), scope, this, scope, hit.getString("token"), hit.getLong("expiresAt"));
            } catch (Exception error) {
                logRateLimited("route_clip_error", error.getClass().getSimpleName());
            }
        }
    }

    /** Called in bmbq.l when the driver leaves the active route and Maps continues on an alternative by itself. */
    public static void onRouteTaken(Object route) {
        if (route != null) invalidateRoute(route, true);
    }

    /** Maps can be halfway along an alternative when it takes over. Start at the step it has reached.
     *  That step can be one without sentences, so compare the step numbers. */
    private static int position(Object guider, List<?> definitions) {
        Object reached = field(field(field(guider, "a"), "d"), "h");
        if (reached instanceof Integer) for (int i = 0; i < definitions.size(); i++) {
            Object number = field(field(definitions.get(i), "h"), "h");
            if (number instanceof Integer && (Integer) number >= (Integer) reached) return i;
        }
        return 0;
    }

    private static void routeStart(Object guider, long generation, boolean switched) {
        long started = SystemClock.elapsedRealtime();
        EARLY.execute(() -> {
            try {
                Context context = appContext;
                if (context == null || GENERATION.get() != generation || !explicitJapanese(context)) return;
                File marker = new File(context.getCacheDir(), "phase11.enabled");
                long age = System.currentTimeMillis() - marker.lastModified();
                if (!marker.isFile() || age < 0 || age >= 1200000L) {
                    Bundle state = providerCall(context, "scope", null);
                    if (state == null || !state.getBoolean("indexed")) return;
                    marker = null;
                    age = 0;
                }
                Object entries = field(guider, "i");
                if (!(entries instanceof List)) {
                    logRateLimited("route_shape_error", "missing definitions");
                    return;
                }
                RouteSession session = new RouteSession(generation, started,
                    marker == null ? Long.MAX_VALUE : started + 1200000L - age, (List<?>) entries, marker);
                synchronized (PredictiveNavigationVoice.class) {
                    if (GENERATION.get() != generation) return;
                    routeSession = session;
                }
                logAsync("route_start", row -> row.put("generation", generation)
                    .put("switched", switched).put("at", started));
                if (switched) session.alternative = guider;
                session.advance(switched ? position(guider, (List<?>) entries) : 0);
                session.tick(context);
            } catch (Exception e) {
                logRateLimited("route_error", e.getClass().getSimpleName());
            }
        });
    }


    // Automatic for indexed Japanese. Legacy TSV remains opt-in. No polling, provider calls or synthesis on the player thread.
    private static final DepartureCache<ReadyClip> DEPARTURES = new DepartureCache<>(2100L);
    private static final AtomicBoolean STARTED = new AtomicBoolean();
    private static final long BENCH_MS = 600_000L;

    private static void startDepartures(Context context) {
        if (context == null || android.os.Build.VERSION.SDK_INT < 28 ||
            !context.getPackageName().equals(android.app.Application.getProcessName()) ||
            !STARTED.compareAndSet(false, true)) return;
        POLL.scheduleWithFixedDelay(() -> LOGS.execute(() -> sweep(context)), 60L, 120L, TimeUnit.SECONDS);
        POLL.schedule(() -> {
            try {
                File list = new File(context.getCacheDir(), "phase10-preload.tsv");
                if (!list.isFile()) { prime(context); return; }
                if (list.length() > 32768 || !explicitJapanese(context)) return;
                long age = System.currentTimeMillis() - list.lastModified();
                if (age < 0 || age > BENCH_MS) return;
                List<String> rows = java.nio.file.Files.readAllLines(list.toPath(), StandardCharsets.UTF_8);
                if (rows.size() < 2 || rows.size() > 33) return;
                boolean prepare = rows.get(0).equals("prepare");
                if (!prepare && !rows.get(0).equals("lookup")) return;
                List<Item> items = new ArrayList<>();
                Set<String> seen = new HashSet<>();
                for (String row : rows.subList(1, rows.size())) {
                    String[] pair = row.split("\\t", -1);
                    if (pair.length != 2 || pair[1].trim().isEmpty() || pair[1].length() > 160 ||
                        !hash(pair[1]).substring(0, 16).equals(pair[0]) || !seen.add(pair[0])) return;
                    items.add(new Item(pair[0], pair[1], items.size(), "DEPARTURE"));
                }
                long now = SystemClock.elapsedRealtime();
                ActivePlan bench = new ActivePlan(0L, 0L, -1, now, items);
                logAsync("preload_start", row -> row.put("count", items.size()).put("prepare", prepare));
                if (prepare) CONTROL.execute(() -> {
                    if (GENERATION.get() == 1L && activePlan == null && explicitJapanese(context))
                        submit(bench, planJson(bench));
                });
                refreshDepartures(context, list, bench, now + BENCH_MS - age, prepare);
            } catch (Exception e) {
                logRateLimited("preload_error", e.getClass().getSimpleName());
            }
        }, 1200L, TimeUnit.MILLISECONDS);
    }

    private static void refreshDepartures(Context context, File list, ActivePlan bench, long until, boolean prepare) {
        long start = SystemClock.elapsedRealtime();
        if (start >= until || (list != null && !list.isFile()) || !explicitJapanese(context)) {
            DEPARTURES.refresh(null, start);
            if (prepare) CONTROL.execute(() -> cancelProvider(0L));
            return;
        }
        try {
            Bundle state = providerCall(context, "scope", null);
            String scope = state != null && state.getBoolean("ok") && state.getBoolean("ready")
                ? state.getString("scope", "") : "";
            if (list == null && (state == null || !state.getBoolean("indexed"))) {
                DEPARTURES.refresh(null, start);
                return;
            }
            if (!DEPARTURES.refresh(scope, start)) return;
            int ready = 0;
            for (Item item : bench.items) {
                long tick = SystemClock.elapsedRealtime();
                if (tick >= until || (list == null && (tick - start >= 550L || routeLoading(tick)))) break;
                if (!fresh(DEPARTURES.get(item.text, SystemClock.elapsedRealtime()), SystemClock.elapsedRealtime())) {
                    Bundle lookup = new Bundle();
                    lookup.putString("text", item.text);
                    lookup.putString("scope", scope);
                    lookup.putInt("speed", SPEED);
                    if (list == null && bench.skipMiss(scope, item.text)) continue;
                    Bundle hit = providerCall(context, "lookup", lookup);
                    if (list == null && hit != null && !hit.getBoolean("hit")) bench.miss(item.text);
                    if (hit == null || !hit.getBoolean("hit") || !scope.equals(hit.getString("scope"))) continue;
                    String uri = hit.getString("uri");
                    if (uri == null) continue;
                    Uri source = Uri.parse(uri);
                    if (!"content".equals(source.getScheme()) || !AUTHORITY.equals(source.getAuthority())) continue;
                    download(context, bench, item, source, hit.getInt("rate"), hit.getLong("bytes"), scope, null, scope, hit.getString("token"), hit.getLong("expiresAt"));
                }
                if (DEPARTURES.get(item.text, SystemClock.elapsedRealtime()) != null) ready++;
            }
            if (ready == bench.items.size() && !bench.submittedOk) {
                bench.submittedOk = true;
                if (prepare) CONTROL.execute(() -> cancelProvider(0L));
                logAsync("preload_ready", row -> row.put("count", bench.items.size()));
            }
        } catch (Exception e) {
            DEPARTURES.refresh(null, start);
            logRateLimited("preload_error", e.getClass().getSimpleName());
        } finally {
            POLL.schedule(() -> refreshDepartures(context, list, bench, until, prepare),
                list == null && SystemClock.elapsedRealtime() - start >= 550L ? 50L : 750L, TimeUnit.MILLISECONDS);
        }
    }


    private static Thread daemon(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }

    public static void setContext(Context context) {
        if (context != null) appContext = context.getApplicationContext();
        startDepartures(appContext);
    }

    private static boolean explicitJapanese(Context context) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(VOICE_PREFS, Context.MODE_PRIVATE);
            String option = prefs.getString(VOICE_OPTION, null);
            return option != null && option.startsWith("ja/") && option.contains("voice_instructions");
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Capture bnby.i's distance argument before the original loop reuses its register. */
    public static void beginUpcomingPlan(int distanceMeters) {
        UPCOMING_DISTANCE.set(distanceMeters);
    }

    /** Called only from the patched bnby.i return sites on Maps' guidance worker. */
    public static void onUpcomingPlan(List<?> plan) {
        int distanceMeters = UPCOMING_DISTANCE.get();
        UPCOMING_DISTANCE.remove();
        Context context = appContext;
        if (context == null || plan == null || plan.isEmpty() || !explicitJapanese(context)) return;
        ArrayList<Item> items = new ArrayList<>();
        HashSet<String> texts = new HashSet<>();
        for (int index = 0; index < plan.size() && items.size() < MAX_ITEMS; index++) {
            Object message = plan.get(index);
            String text = invokeString(message, "c");
            if (text == null || text.trim().isEmpty() || text.length() > 4000 || !texts.add(text)) continue;
            String kind = enumName(field(message, "d"));
            String id = hash(text).substring(0, 16);
            items.add(new Item(id, text, items.size(), kind));
        }
        if (items.isEmpty()) return;
        long generation = GENERATION.get();
        final ActivePlan next;
        final boolean generationChanged;
        synchronized (PredictiveNavigationVoice.class) {
            ActivePlan previous = activePlan;
            generationChanged = previous == null || previous.generation != generation;
            if (previous != null && previous.generation == generation) {
                boolean subset = items.size() <= previous.items.size();
                if (subset) {
                    for (Item item : items) {
                        if (!previous.ids.contains(item.id)) {
                            subset = false;
                            break;
                        }
                    }
                }
                if (subset && items.size() == previous.items.size() && previous.texts.equals(texts)) return;
            }
            next = new ActivePlan(generation, SEQUENCE.incrementAndGet(), distanceMeters,
                SystemClock.elapsedRealtime(), items);
            activePlan = next;
            READY.keySet().retainAll(next.texts);
            if (generationChanged) {
                activeScopeId = "";
                READY.clear();
            }
        }
        ensurePolling();
        String json = planJson(next);
        CONTROL.execute(() -> submit(next, json));
    }

    /** Called when bmbq.j installs a non-null active route guider. */
    public static void onActiveRoute(Object route) {
        if (route == null) return;
        invalidateRoute(route, false);
    }

    /** Called before bmbq.u returns; only a successful alternate-route switch invalidates. */
    public static void onRouteSwitch(boolean changed, Object route) {
        if (changed && route != null) invalidateRoute(route, true);
    }

    private static synchronized void invalidateRoute(Object route, boolean switched) {
        ActivePlan previous = activePlan;
        long generation = GENERATION.incrementAndGet();
        activePlan = null;
        routeSession = null;
        activeScopeId = "";
        READY.clear();
        synchronized (POLL_LOCK) {
            if (pollFuture != null) pollFuture.cancel(false);
            pollFuture = null;
        }
        long oldGeneration = previous == null ? generation - 1 : previous.generation;
        CONTROL.execute(() -> { cancelProvider(0L); cancelProvider(oldGeneration); });
        routeStart(route, generation, switched);
        logAsync("route_changed", row -> {
            row.put("oldGeneration", oldGeneration);
            row.put("generation", generation);
            row.put("hadPlan", previous != null);
        });
    }

    /** Called at the bmbq.q navigation teardown entry. */
    public static synchronized void onNavigationStopped() {
        ActivePlan previous = activePlan;
        long generation = GENERATION.incrementAndGet();
        activePlan = null;
        routeSession = null;
        activeScopeId = "";
        READY.clear();
        synchronized (POLL_LOCK) {
            if (pollFuture != null) pollFuture.cancel(false);
            pollFuture = null;
        }
        long oldGeneration = previous == null ? generation - 1 : previous.generation;
        CONTROL.execute(() -> { cancelProvider(0L); cancelProvider(oldGeneration); });
        logAsync("navigation_stopped", row -> {
            row.put("oldGeneration", oldGeneration);
            row.put("generation", generation);
            row.put("hadPlan", previous != null);
        });
    }

    private static void ensurePolling() {
        synchronized (POLL_LOCK) {
            if (pollFuture == null || pollFuture.isDone()) {
                pollFuture = POLL.scheduleWithFixedDelay(PredictiveNavigationVoice::pollOnce,
                    250L, 400L, TimeUnit.MILLISECONDS);
            }
        }
    }

    private static void submit(ActivePlan plan, String json) {
        Context context = appContext;
        if (context == null) return;
        try {
            android.os.Bundle extras = new android.os.Bundle();
            extras.putString("plan", json);
            android.os.Bundle result = context.getContentResolver().call(
                Uri.parse("content://" + AUTHORITY), "submit", null, extras);
            boolean ok = result != null && result.getBoolean("ok", false);
            String scope = result == null ? null : result.getString("scope");
            if (activePlan == plan) plan.submittedOk = ok;
            logAsync("plan_submitted", row -> {
                row.put("generation", plan.generation);
                row.put("planSeq", plan.sequence);
                row.put("count", plan.items.size());
                row.put("ok", ok);
                if (scope != null) row.put("scope", scope);
                if (!ok && result != null) row.put("error", result.getString("error", "submit_rejected"));
            });
            if (!ok) {
                POLL_LOGGED.set(false);
            }
        } catch (Throwable error) {
            logRateLimited("submit_error", error.getClass().getSimpleName());
        }
    }

    private static void cancelProvider(long generation) {
        Context context = appContext;
        if (context == null) return;
        try {
            android.os.Bundle extras = new android.os.Bundle();
            extras.putLong("generation", generation);
            context.getContentResolver().call(Uri.parse("content://" + AUTHORITY), "cancel", null, extras);
        } catch (Throwable error) {
            logRateLimited("cancel_error", error.getClass().getSimpleName());
        }
    }

    private static void pollOnce() {
        ActivePlan plan = activePlan;
        Context context = appContext;
        if (plan == null || context == null || GENERATION.get() != plan.generation) return;
        Bundle scopeResult = providerCall(context, "scope", null);
        if (scopeResult == null || !scopeResult.getBoolean("ok", false) ||
            !scopeResult.getBoolean("ready", false)) {
            if (!READY.isEmpty()) READY.clear();
            if (POLL_LOGGED.compareAndSet(false, true)) {
                logAsync("provider_unavailable", row -> row.put("generation", plan.generation));
            }
            return;
        }
        POLL_LOGGED.set(false);
        String scope = scopeResult.getString("scope", "");
        if (scope.isEmpty() || activePlan != plan || GENERATION.get() != plan.generation) return;
        planLease = SystemClock.elapsedRealtime() + 2100L;
        if (!scope.equals(activeScopeId)) {
            String previous = activeScopeId;
            activeScopeId = scope;
            READY.clear();
            logAsync("scope_changed", row -> {
                row.put("generation", plan.generation);
                row.put("newScope", scope);
                row.put("hadScope", !previous.isEmpty());
                row.put("dialogueProfile", scopeResult.getString("dialogueProfile", ""));
                row.put("backend", scopeResult.getString("backend", ""));
            });
            if (!previous.isEmpty() || !plan.submittedOk) {
                CONTROL.execute(() -> submit(plan, planJson(plan)));
            }
        }
        for (Item item : plan.items) {
            if (fresh(READY.get(item.text), SystemClock.elapsedRealtime())) continue;
            if (activePlan != plan || GENERATION.get() != plan.generation) return;
            Bundle request = new Bundle();
            request.putString("text", item.text);
            request.putInt("speed", SPEED);
            request.putString("scope", scope);
            boolean indexed = scopeResult.getBoolean("indexed");
            if (indexed && plan.skipMiss(scope, item.text)) continue;
            Bundle hit = providerCall(context, "lookup", request);
            if (hit == null || !hit.getBoolean("hit", false)) {
                if (indexed && hit != null) plan.miss(item.text);
                continue;
            }
            if (!scope.equals(hit.getString("scope", ""))) continue;
            String uri = hit.getString("uri");
            int rate = hit.getInt("rate", 0);
            long bytes = hit.getLong("bytes", 0L);
            if (uri == null) continue;
            try {
                download(context, plan, item, Uri.parse(uri), rate, bytes, null, null, scope, hit.getString("token"), hit.getLong("expiresAt"));
            } catch (Throwable error) {
                logRateLimited("download_error", error.getClass().getSimpleName());
            }
        }
    }

    private static Bundle providerCall(Context context, String method, Bundle extras) {
        try {
            return context.getContentResolver().call(
                Uri.parse("content://" + AUTHORITY), method, null, extras);
        } catch (Throwable error) {
            logRateLimited(method + "_error", error.getClass().getSimpleName());
            return null;
        }
    }

    private static void download(Context context, ActivePlan plan, Item item, Uri uri, int rate, long expected, String benchScope, RouteSession early,
            String offerScope, String token, long expiresAt)
        throws IOException {
        long started = SystemClock.elapsedRealtime();
        if (rate < 8_000 || rate > 192_000 || expected <= 0 || (expected & 1L) != 0 || expected > rate * 2L * 30L) {
            throw new IOException("Invalid prepared PCM length");
        }
        File directory = new File(new File(context.getCacheDir(), "predictive-navigation"), early != null ? "route-" + early.generation + "-" + benchScope : benchScope == null ? "gen-" + plan.generation : "bench-" + benchScope);
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot create handoff directory");
        if (token != null && (!token.matches("[0-9a-f-]{36}") || RETIRED.containsKey(token))) return;
        if (keep(plan, item, benchScope, early, token, expiresAt)) return;
        String suffix = token == null ? "" : "-" + hash(token).substring(0, 16);
        File target = new File(directory, "cue-" + item.id + suffix + ".mp3");
        File partial = new File(directory, target.getName() + ".part");
        try {
            try (ParcelFileDescriptor.AutoCloseInputStream input = new ParcelFileDescriptor.AutoCloseInputStream(
                    context.getContentResolver().openFileDescriptor(uri, "r"))) {
                writeWave(partial, input, expected, rate);
            }
        } catch (Throwable error) {
            partial.delete();
            if (error instanceof IOException) throw (IOException) error;
            throw new IOException("Cannot read prepared PCM", error);
        }
        target.delete();
        if (!partial.renameTo(target)) {
            partial.delete();
            throw new IOException("Cannot publish handoff clip");
        }
        if (benchScope == null && (!activeScopeId.equals(offerScope) || activePlan != plan || GENERATION.get() != plan.generation)) {
            target.delete();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        ReadyClip clip = new ReadyClip(plan.generation, plan.sequence, item.id, target, rate, expected, now, offerScope, token, expiresAt);
        if (early != null) {
            if (!early.current() || !early.cache.publish(benchScope, item.text, clip, now)) {
                target.delete();
                return;
            }
        } else if (benchScope == null) READY.put(item.text, clip);
        else if (!DEPARTURES.publish(benchScope, item.text, clip, now)) return;
        logAsync(early != null ? "route_downloaded" : benchScope == null ? "ready_downloaded" : "preload_downloaded", row -> {
            row.put("generation", plan.generation);
            row.put("planSeq", plan.sequence);
            row.put("id", item.id);
            row.put("bytes", expected);
            row.put("audioMs", expected * 1000.0 / (rate * 2.0));
            row.put("downloadMs", now - started);
            row.put("leadMs", now - plan.receivedAt);
        });
    }

    private static void writeWave(File target, InputStream input, long pcmBytes, int sampleRate) throws IOException {
        try (FileOutputStream output = new FileOutputStream(target)) {
            ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            header.put("RIFF".getBytes(StandardCharsets.US_ASCII));
            header.putInt((int) (36L + pcmBytes));
            header.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII));
            header.putInt(16);
            header.putShort((short) 1);
            header.putShort((short) 1);
            header.putInt(sampleRate);
            header.putInt(sampleRate * 2);
            header.putShort((short) 2);
            header.putShort((short) 16);
            header.put("data".getBytes(StandardCharsets.US_ASCII));
            header.putInt((int) pcmBytes);
            output.write(header.array());
            byte[] buffer = new byte[8192];
            long total = 0L;
            while (true) {
                int count = input.read(buffer);
                if (count < 0) break;
                total += count;
                if (total > pcmBytes) throw new IOException("Prepared PCM grew while copying");
                output.write(buffer, 0, count);
            }
            if (total != pcmBytes) throw new EOFException("Prepared PCM length changed");
        }
    }

    /**
     * Called at the very start of bmyj.a(bncc). This path is memory-only: it never
     * waits for inference or performs provider IPC. A miss returns null so Maps
     * immediately executes the original custom 88-fragment resolver.
     */
    public static Object resolvePlayer(Object bmyj, Object bncc) {
        Context context = appContext;
        if (context == null || bmyj == null || bncc == null) return null;
        String text = invokeString(bncc, "c");
        if (text == null) return null;
        String id = hash(text).substring(0, 16);
        long generation = GENERATION.get();
        RouteSession early = routeSession;
        long requested = SystemClock.elapsedRealtime();
        if (early != null && early.generation == generation && early.current()) {
            boolean covered = early.keys.contains(text);
            logAsync("route_request", row -> row.put("id", id).put("generation", generation)
                .put("candidate", covered).put("at", requested));
            EARLY.execute(() -> early.follow(field(bncc, "e")));
        }
        ReadyClip candidate = READY.get(text);
        boolean departure = !usable(candidate, requested) || candidate.generation != generation ||
            requested >= planLease || !candidate.scope.equals(activeScopeId);
        ReadyClip local = departure ? DEPARTURES.get(text, requested) : candidate;
        boolean fromRoute = !usable(local, requested) && early != null && early.generation == generation;
        ReadyClip clip = fromRoute && early != null ? early.get(text, requested) : local;
        if (!usable(clip, requested) || !explicitJapanese(context)) {
            logPlayback(false, generation, id, clip == null ? -1L : clip.readyAt);
            return null;
        }
        try {
            Field bundleField = findField(bmyj.getClass(), "b");
            bundleField.setAccessible(true);
            if (bundleField.get(bmyj) == null) {
                if (fromRoute) early.cache.discard(text, clip); else if (departure) DEPARTURES.discard(text, clip); else READY.remove(text, clip);
                logPlayback(false, generation, id, clip.readyAt);
                return null;
            }
            ClassLoader loader = bmyj.getClass().getClassLoader();
            Class<?> factoryClass = Class.forName("bmze", false, loader);
            Class<?> gainClass = Class.forName("bnbj", false, loader);
            Class<?> streamClass = Class.forName("bnat", false, loader);
            Class<?> preferencesClass = Class.forName("azqf", false, loader);
            Field factoryField = findField(bmyj.getClass(), "d");
            Field preferencesField = findField(bmyj.getClass(), "f");
            factoryField.setAccessible(true);
            preferencesField.setAccessible(true);
            Object factory = factoryField.get(bmyj);
            Object preferences = preferencesField.get(bmyj);
            Object gain = gainClass.getMethod("a", preferencesClass).invoke(null, preferences);
            Field streamField = streamClass.getDeclaredField("g");
            streamField.setAccessible(true);
            Object stream = streamField.get(null);
            Object player = factoryClass.getMethod("a", File.class, gainClass, streamClass)
                .invoke(factory, clip.file, gain, stream);
            if (player == null) {
                if (fromRoute) early.cache.discard(text, clip); else if (departure) DEPARTURES.discard(text, clip); else READY.remove(text, clip);
                logPlayback(false, generation, id, clip.readyAt);
                return null;
            }
            if (generation != GENERATION.get() ||
                (fromRoute ? early.get(text, SystemClock.elapsedRealtime()) : departure ? DEPARTURES.get(text, SystemClock.elapsedRealtime()) : READY.get(text)) != clip) {
                logPlayback(false, generation, id, clip.readyAt);
                return null;
            }
            if (departure) logAsync(fromRoute ? "route_selected" : "preload_selected", row -> row.put("id", id).put("generation", generation));
            if (!validSelection(generation, text, clip)) return null;
            watch(player, generation, text, clip);
            logPlayback(true, generation, id, clip.readyAt);
            return player;
        } catch (Throwable error) {
            if (fromRoute) early.cache.discard(text, clip); else if (departure) DEPARTURES.discard(text, clip); else READY.remove(text, clip);
            if (!playerErrorLogged) {
                playerErrorLogged = true;
                logRateLimited("player_error", error.getClass().getSimpleName());
            }
            logPlayback(false, generation, id, clip.readyAt);
            return null;
        }
    }

    private static String planJson(ActivePlan plan) {
        try {
            JSONObject root = new JSONObject();
            root.put("generation", plan.generation);
            root.put("sequence", plan.sequence);
            root.put("distance", plan.distanceMeters);
            root.put("speed", SPEED);
            JSONArray items = new JSONArray();
            for (Item item : plan.items) {
                items.put(new JSONObject().put("id", item.id).put("text", item.text)
                    .put("order", item.order).put("kind", item.kind == null ? "" : item.kind));
            }
            root.put("items", items);
            return root.toString();
        } catch (Throwable error) {
            return "{}";
        }
    }

    private static void logPlayback(boolean hit, long generation, String id, long readyAt) {
        long now = SystemClock.elapsedRealtime();
        logAsync(hit ? "playback_hit" : "playback_miss", row -> {
            row.put("generation", generation);
            row.put("id", id);
            if (readyAt > 0L) row.put("ageMs", now - readyAt);
        });
    }

    private static void logAsync(String event, JsonWriter writer) {
        LOGS.execute(() -> {
            try {
                JSONObject row = new JSONObject();
                row.put("t", SystemClock.elapsedRealtime());
                row.put("event", event);
                writer.write(row);
                Log.i(TAG, row.toString());
            } catch (Throwable ignored) { }
        });
    }

    private static void logRateLimited(String event, String detail) {
        LOGS.execute(() -> {
            long now = SystemClock.elapsedRealtime();
            Long previous = LOG_LIMITS.get(event);
            if (previous != null && now - previous < MAX_AGE_MS) return;
            LOG_LIMITS.put(event, now);
            try {
                Log.i(TAG, new JSONObject().put("t", now).put("event", event).put("detail", detail).toString());
            } catch (Throwable ignored) { }
        });
    }

    private interface JsonWriter { void write(JSONObject row) throws Exception; }

    private static Object field(Object target, String name) {
        if (target == null) return null;
        try {
            Field field = findField(target.getClass(), name);
            field.setAccessible(true);
            return field.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        Class<?> current = type;
        while (current != null) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static String invokeString(Object target, String method) {
        if (target == null) return null;
        try {
            Object value = target.getClass().getMethod(method).invoke(target);
            return value == null ? null : value.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String enumName(Object value) {
        return value == null ? null : value.toString();
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder output = new StringBuilder(digest.length * 2);
            for (byte item : digest) output.append(String.format("%02x", item & 0xff));
            return output.toString();
        } catch (Throwable error) {
            return Integer.toHexString(value.hashCode());
        }
    }

    private static final class Item {
        final String id;
        final String text;
        final int order;
        final String kind;

        Item(String id, String text, int order, String kind) {
            this.id = id;
            this.text = text;
            this.order = order;
            this.kind = kind;
        }
    }

    private static final class ActivePlan {
        final long generation;
        final long sequence;
        final int distanceMeters;
        final long receivedAt;
        final List<Item> items;
        final Set<String> ids = new HashSet<>();
        final Set<String> texts = new HashSet<>();
        volatile boolean submittedOk;
        final java.util.Map<String, Long> misses = new java.util.HashMap<>();
        String missScope = "";
        boolean skipMiss(String scope, String raw) {
            if (!scope.equals(missScope)) {
                missScope = scope;
                misses.clear();
            }
            return misses.getOrDefault(raw, 0L) > SystemClock.elapsedRealtime();
        }
        void miss(String raw) { misses.put(raw, SystemClock.elapsedRealtime() + 30000L); }

        ActivePlan(long generation, long sequence, int distanceMeters, long receivedAt, List<Item> items) {
            this.generation = generation;
            this.sequence = sequence;
            this.distanceMeters = distanceMeters;
            this.receivedAt = receivedAt;
            this.items = items;
            for (Item item : items) {
                ids.add(item.id);
                texts.add(item.text);
            }
        }
    }

    private static final class ReadyClip {
        final long generation;
        final long sequence;
        final String id;
        final File file;
        final int sampleRate;
        final long bytes;
        final long readyAt;
        final String scope, token;
        volatile long expiresAt, askAgainAt;

        ReadyClip(long generation, long sequence, String id, File file, int sampleRate, long bytes, long readyAt, String scope, String token, long expiresAt) {
            this.generation = generation;
            this.sequence = sequence;
            this.id = id;
            this.file = file;
            this.sampleRate = sampleRate;
            this.bytes = bytes;
            this.readyAt = readyAt;
            this.scope = scope;
            this.token = token;
            this.expiresAt = expiresAt;
        }
    }
}
