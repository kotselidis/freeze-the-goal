package demo.whatif;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;
import uk.ac.manchester.tornado.api.GridScheduler;
import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.TaskGraph;
import uk.ac.manchester.tornado.api.TornadoExecutionPlan;
import uk.ac.manchester.tornado.api.WorkerGrid1D;
import uk.ac.manchester.tornado.api.enums.DataTransferMode;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/** Asks the GPU for many futures and takes their mean. */
final class Lab implements AutoCloseable {

    static final int FUTURES = 1 << 16, CASES = 1024;
    static final double RUNS = 6; // m/s, for how long somebody needs to another place

    private static final double FAIR = 2.5; // m from the ball: closer would be no better place, but simply the ball

    /** Where the visitor put a player. */
    record Move(int player, double x, double y) {
    }

    /** What to try. @param who is tried elsewhere, or -1 @param changed whether the visitor's changes count */
    record Try(int frame, int who, double x, double y, boolean changed) {
    }

    /** @param goal,shot parts of the futures with a goal, and with any shot */
    record Chance(double goal, double shot) {
    }

    /** A place for a player, and how likely a goal is if he stands there. */
    record Place(double x, double y, double goal) {
    }

    /** The best single change. @param far how far away, in m */
    record Fix(int player, double x, double y, double far, double goal) {
    }

    record Film(String end, float[] places) {
    }

    final Clip clip;
    private final FloatArray brain;
    final FloatArray moments;
    private final FloatArray moved = new FloatArray(3 * Futures.PLAYERS), cases = new FloatArray(CASES * Futures.CASE);
    private final IntArray size = new IntArray(2);
    private final FloatArray ends = new FloatArray(2 * FUTURES);
    private final TornadoExecutionPlan plan;
    double ms; // that the last futures needed

    Lab(Clip clip) throws IOException {
        this(clip, clip.moments(), Brain.load());
    }

    /** @param moments also of another match */
    Lab(Clip clip, FloatArray moments, FloatArray brain) {
        this.clip = clip;
        this.moments = moments;
        this.brain = brain;
        var graph = new TaskGraph("lab").transferToDevice(DataTransferMode.FIRST_EXECUTION, moments, brain).transferToDevice(DataTransferMode.EVERY_EXECUTION, moved, cases, size)
                .task("play", Futures::play, new KernelContext(), moments, moved, cases, brain, size, ends)
                .transferToHost(DataTransferMode.EVERY_EXECUTION, ends);
        var grid = new WorkerGrid1D(FUTURES);
        grid.setLocalWork(64, 1, 1);
        var grids = new GridScheduler("lab.play", grid);
        plan = new TornadoExecutionPlan(graph.snapshot());
        plan.withGridScheduler(grids);
    }

    void set(List<Move> moves) {
        for (int p = 0; p < Futures.PLAYERS; p++) {
            moved.set(3 * p, 0);
        }
        for (var m : moves) {
            moved.set(3 * m.player, 1);
            moved.set(3 * m.player + 1, (float) m.x);
            moved.set(3 * m.player + 2, (float) m.y);
        }
    }

    void set(int i, Try t) {
        int at = i * Futures.CASE;
        cases.set(at, t.frame);
        cases.set(at + 1, t.who);
        cases.set(at + 2, (float) t.x);
        cases.set(at + 3, (float) t.y);
        cases.set(at + 4, t.changed ? 1 : 0);
    }

    /** All tries have the same luck, so that they can be compared. */
    List<Chance> play(List<Move> moves, List<Try> tries) {
        return play(moves, tries, FUTURES);
    }

    private List<Chance> play(List<Move> moves, List<Try> tries, int futures) {
        set(moves);
        for (int i = 0; i < tries.size(); i++) {
            set(i, tries.get(i));
        }
        int each = futures / tries.size();
        size.set(0, tries.size());
        size.set(1, each * tries.size());
        long start = System.nanoTime();
        plan.execute();
        ms = (System.nanoTime() - start) / 1e6;
        var all = new ArrayList<Chance>();
        for (int i = 0; i < tries.size(); i++) {
            double shots = 0, goals = 0;
            for (int k = 0; k < each; k++) {
                shots += ends.get(2 * (k * tries.size() + i));
                goals += ends.get(2 * (k * tries.size() + i) + 1);
            }
            all.add(new Chance(goals / each, shots / each));
        }
        return all;
    }

    /** As it was, and with the changes. */
    List<Chance> compare(int frame, List<Move> moves) {
        return play(moves, List.of(new Try(frame, -1, 0, 0, false), new Try(frame, -1, 0, 0, true)), FUTURES / 2); // sooner, while the visitor drags
    }

    /** How the danger grew, in the match as it was. @param every so many frames */
    List<Chance> grew(int every) {
        var tries = new ArrayList<Try>();
        for (int f = clip.won; f < clip.passes.getLast().at(); f += every) {
            tries.add(new Try(f, -1, 0, 0, false));
        }
        return play(List.of(), tries);
    }

    /** Where should he have stood? Tries places around him, 1 m apart. */
    List<Place> places(int frame, List<Move> moves, int who, int far) {
        var tries = new ArrayList<Try>();
        double x = clip.x(who, frame), y = clip.y(who, frame);
        for (int i = -far; i <= far; i++) {
            for (int j = -far; j <= far; j++) {
                if (i * i + j * j <= far * far && fair(frame, x + i, y + j) && Math.abs(x + i) < Futures.LENGTH && Math.abs(y + j) < Futures.WIDTH) {
                    tries.add(new Try(frame, who, x + i, y + j, true));
                }
            }
        }
        var chances = play(moves, tries);
        var all = new ArrayList<Place>();
        for (int i = 0; i < tries.size(); i++) { // each place with its neighbours, because a few hundred futures alone are not exact
            double sum = 0, weight = 0;
            for (int k = 0; k < tries.size(); k++) {
                double dx = tries.get(i).x - tries.get(k).x, dy = tries.get(i).y - tries.get(k).y, w = Math.exp(-(dx * dx + dy * dy) / 2.5);
                sum += w * chances.get(k).goal;
                weight += w;
            }
            all.add(new Place(tries.get(i).x, tries.get(i).y, sum / weight));
        }
        return all;
    }

    private boolean fair(int frame, double x, double y) {
        return Math.hypot(x - clip.ball(0, frame), y - clip.ball(1, frame)) >= FAIR;
    }

    /** The change of one defender by a few metres that helps most. */
    Fix best(int frame, List<Move> moves) {
        var tries = new ArrayList<Try>();
        for (int p = 1; p < Futures.DEFENDERS; p++) {
            double x = clip.x(p, frame), y = clip.y(p, frame);
            for (int i = 0; i < 24; i++) {
                double far = 1.5 + i / 8 * 1.25, turn = i % 8 * Math.PI / 4;
                if (fair(frame, x + far * Math.cos(turn), y + far * Math.sin(turn))) {
                    tries.add(new Try(frame, p, x + far * Math.cos(turn), y + far * Math.sin(turn), true));
                }
            }
        }
        var chances = play(moves, tries);
        var order = new ArrayList<Integer>();
        for (int i = 0; i < tries.size(); i++) {
            order.add(i);
        }
        order.sort((a, b) -> Double.compare(chances.get(a).goal, chances.get(b).goal));
        var few = order.subList(0, 12).stream().map(tries::get).toList(); // and these again, more exactly, or the luckiest would win
        var again = play(moves, few);
        int best = 0;
        for (int i = 1; i < few.size(); i++) {
            best = again.get(i).goal < again.get(best).goal ? i : best;
        }
        var t = few.get(best);
        return new Fix(t.who, t.x, t.y, Math.hypot(t.x - clip.x(t.who, frame), t.y - clip.y(t.who, frame)), again.get(best).goal);
    }

    /** One of the futures, to look at. */
    Film film(int frame, List<Move> moves, int sample) {
        set(moves);
        set(0, new Try(frame, -1, 0, 0, true));
        var film = new FloatArray(Futures.STEPS * (2 * Futures.PLAYERS + 2));
        int end = Futures.future(moments, moved, cases, brain, 0, sample, film, 0, 1);
        int each = 2 * Futures.PLAYERS + 2, steps = Futures.STEPS;
        while (steps > 1 && film.get((steps - 1) * each) == 0 && film.get((steps - 1) * each + each - 2) == 0) { // it was over before
            steps--;
        }
        return new Film(new String[] {"GOAL", "SHOT", "LOST", "NOTHING"}[end], Arrays.copyOf(film.toHeapArray(), steps * each));
    }

    /** The same in Java. */
    Chance inJava(int i, int many) {
        var ends = new FloatArray(2 * many);
        IntStream.range(0, many).parallel().forEach(k -> Futures.future(moments, moved, cases, brain, i, k, ends, 2 * k, 0));
        return new Chance(IntStream.range(0, many).mapToDouble(k -> ends.get(2 * k + 1)).sum() / many, IntStream.range(0, many).mapToDouble(k -> ends.get(2 * k)).sum() / many);
    }

    String gpu() {
        var device = TornadoExecutionPlan.getDevice(0, 0);
        return device.getPhysicalDevice().getDeviceName().strip() + ", " + device.getTornadoVMBackend().name();
    }

    @Override
    public void close() {
        try {
            plan.close();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
