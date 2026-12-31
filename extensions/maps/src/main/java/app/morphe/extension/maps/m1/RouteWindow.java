package app.morphe.extension.maps.m1;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Speculative lookup keys only. Never derive an instruction to play from a step.
 * Maps holds every sentence it may say for a maneuver, with the distances each one is for.
 */
final class RouteWindow {
    static final int LIMIT = 48;
    static final int STEPS = 6;
    static final int SCAN_LIMIT = 48;
    /** Every reachable distance of this many upcoming maneuvers comes before any later one. */
    static final int NEAR = 2;
    private static final String DISTANCE = "$IN_X_DISTANCE";
    // Maps fills the distance in itself, rounded like this. Below BELOW[i] metres it says SAID[i].
    private static final int[] BELOW = {95, 145, 190, 280, 370, 460, 550, 750, 950, 1300, 1850};
    private static final String[] SAID = {"50 m ", "100 m ", "150 m ", "200 m ", "300 m ", "400 m ", "500 m ",
        "600 m ", "800 m ", "1 キロ", "1.5 キロ"};
    private final List<Set<String>> order = new ArrayList<>();

    RouteWindow() {
        for (int i = 0; i < 4; i++) order.add(new LinkedHashSet<>());
    }

    /**
     * @param maneuver 1 for the next maneuver
     * @param text what Maps says between far and near metres before the maneuver
     * @param preferred the sentence Maps plans to use, the others are for other distances
     * @param approach length of the road up to the maneuver, 0 if unknown
     */
    void add(int maneuver, String text, int far, int near, boolean preferred, int approach) {
        if (text == null || text.trim().isEmpty() || text.length() > 400 ||
                text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0 || text.indexOf('\0') >= 0) return;
        if (approach > 0 && near > approach + 50L) return;
        Set<String> group = order.get((maneuver <= NEAR ? 0 : 2) + (preferred ? 0 : 1));
        if (!text.contains(DISTANCE)) {
            group.add(text);
            return;
        }
        long end = Math.min(far, approach > 0 ? approach + 50L : far);
        for (int i = 0, from = 0; i < BELOW.length; from = BELOW[i++])
            if (from <= end && BELOW[i] > near + 1L) group.add(text.replace(DISTANCE, "およそ " + SAID[i] + "先"));
        // Two whole kilometres are enough. Maps rarely speaks from further away.
        long km = Math.max(2, (near + 501L) / 1000);
        for (long k = km; k < km + 2 && k * 1000 - 500 <= end && end >= 1850; k++)
            group.add(text.replace(DISTANCE, "およそ " + k + " キロ先"));
    }

    List<String> keys() {
        Set<String> keys = new LinkedHashSet<>();
        for (Set<String> group : order)
            for (String text : group) if (keys.size() < LIMIT) keys.add(text);
        return new ArrayList<>(keys);
    }
}
