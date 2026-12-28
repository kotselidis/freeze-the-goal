package demo.whatif;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.ObjectMapper;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

/** A few seconds of a real match: where all players and the ball were, 25 times a second. The attack goes to the right. Metres, from the middle of the pitch. */
final class Clip {

    static final int RATE = 25;
    static final int PLAYERS = Futures.PLAYERS, DEFENDERS = Futures.DEFENDERS;
    private static final double TOUCH = 1.25; // m
    private static final int CONTROLS = 8; // frames

    /** As it is in the file, in cm. @param match with the score after this goal @param from which match, for the players who have not seen it */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Data(String match, String when, String from, List<Player> players, int[][] x, int[][] y, int[][] ball) {
    }

    /** @param number 0 if he was sent off */
    record Player(int number, String place) {
    }

    /** The names of all goals. */
    static List<String> all() throws IOException {
        try (var in = Clip.class.getResourceAsStream("/data/goals.txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
    }

    /** The ball goes from one player to another, or into the goal. @param to who, or -1 for a shot @param at,until frames */
    record Pass(int from, int to, int at, int until) {
    }

    final Data data;
    final int frames;
    final int[] holder; // of the attackers, or -1
    final int[] next; // who gets the ball that is on its way, or -1
    final List<Pass> passes = new ArrayList<>();
    final int goal; // the frame in which the ball crosses the line
    final int won; // the frame in which the attackers win the ball

    Clip(String name) throws IOException {
        try (var in = Clip.class.getResourceAsStream("/data/goals/" + name + ".json")) {
            data = new ObjectMapper().readValue(in, Data.class);
        }
        frames = data.x[0].length;
        int end = 0;
        while (end < frames - 1 && data.ball[0][end] < 5240 && !(data.ball[0][end] > 5050 && Math.abs(data.ball[1][end]) < 400 && data.ball[0][end] == data.ball[0][end + 1] && data.ball[1][end] == data.ball[1][end + 1])) { // or it is no longer followed
            end++;
        }
        goal = end;
        holder = new int[frames];
        next = new int[frames];
        int first = -1;
        for (int controls = CONTROLS; controls > 0; controls /= 2) { // if they only touch it briefly, that must do
            first = passes(controls);
            if (first >= 0 && first < passes.getLast().at - 2 * RATE) {
                break;
            }
        }
        won = first;
        for (int f = 0, i = 0; f < frames; f++) {
            while (i < passes.size() - 1 && f > passes.get(i).until) {
                i++;
            }
            next[f] = f < won ? holder[won] : passes.get(i).to;
        }
    }

    /** Finds the passes. @param controls frames until somebody has the ball @return when the first one has it, or -1 */
    private int passes(int controls) {
        passes.clear();
        int with = -1, since = 0, first = -1, kept = 0;
        for (int f = 0; f < frames; f++) {
            int near = -1;
            for (int p = DEFENDERS; p < PLAYERS && f < goal; p++) {
                if (gap(p, f) < TOUCH && data.ball[2][f] < 200 && (near < 0 || gap(p, f) < gap(near, f))) {
                    near = p;
                }
            }
            holder[f] = near;
            kept = near >= 0 && f > 0 && holder[f - 1] == near ? kept + 1 : 0;
            if (first < 0 && kept == controls) {
                first = f - controls;
                with = near;
            }
            if (near >= 0 && first >= 0) {
                if (near != with) {
                    passes.add(new Pass(with, near, since, f));
                }
                with = near;
                since = f + 1;
            }
        }
        passes.add(new Pass(with, -1, since, goal));
        return first;
    }

    double x(int p, int f) {
        return data.x[p][f] / 100.0;
    }

    double y(int p, int f) {
        return data.y[p][f] / 100.0;
    }

    double ball(int axis, int f) {
        return data.ball[axis][f] / 100.0;
    }

    private double gap(int p, int f) {
        return Math.hypot(x(p, f) - ball(0, f), y(p, f) - ball(1, f));
    }

    boolean plays(int p) {
        return data.players.get(p).number > 0;
    }

    /** m/s, over a fifth of a second. */
    double speed(int[] of, int f) {
        int a = Math.max(0, f - 2), b = Math.min(frames - 1, f + 2);
        return (of[b] - of[a]) / 100.0 * RATE / (b - a);
    }

    /** All moments, for the GPU. */
    void moments(FloatArray all) {
        for (int f = 0; f < frames; f++) {
            int at = f * Futures.MOMENT;
            for (int p = 0; p < PLAYERS; p++) {
                all.set(at + 4 * p, (float) x(p, f));
                all.set(at + 4 * p + 1, (float) y(p, f));
                all.set(at + 4 * p + 2, (float) speed(data.x[p], f));
                all.set(at + 4 * p + 3, (float) speed(data.y[p], f));
            }
            int b = at + 4 * PLAYERS;
            all.set(b, (float) ball(0, f));
            all.set(b + 1, (float) ball(1, f));
            all.set(b + 2, (float) speed(data.ball[0], f));
            all.set(b + 3, (float) speed(data.ball[1], f));
            int i = 0;
            while (i < passes.size() - 1 && f >= passes.get(i + 1).at) {
                i++;
            }
            var pass = passes.get(i); // the last that has begun, or the first
            boolean gone = f >= pass.at, flies = gone && pass.to >= 0 && f < pass.until;
            all.set(b + 4, gone && pass.to >= 0 ? pass.to : pass.from);
            all.set(b + 5, flies ? 1 : 0);
            all.set(b + 6, flies ? 0 : Math.max(0, f - (gone ? pass.until : won)) / (float) RATE);
        }
    }
}
