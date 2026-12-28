package demo.whatif;

import java.util.ArrayList;
import java.util.List;
import uk.ac.manchester.tornado.api.GridScheduler;
import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.TaskGraph;
import uk.ac.manchester.tornado.api.TornadoExecutionPlan;
import uk.ac.manchester.tornado.api.WorkerGrid1D;
import uk.ac.manchester.tornado.api.enums.DataTransferMode;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/** Asks the GPU for a million futures and counts them. */
final class Lab implements AutoCloseable {

    static final int FUTURES = 1 << 20, CASES = 1024;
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
    /** How the players decide: fitted to the first half of a match, and to how often passes in six others lead to a shot. */
    final FloatArray habits = FloatArray.fromElements(0.038f, 20.4f, 0.378f, 0.498f, 0.366f, 1.63f, 0.697f);
    final FloatArray moments;
    private final FloatArray moved = new FloatArray(3 * Futures.PLAYERS), cases = new FloatArray(CASES * Futures.CASE);
    private final IntArray size = new IntArray(2), counts = new IntArray(CASES * Futures.ENDS);
    private final TornadoExecutionPlan plan;
    double ms; // that the last million needed

    Lab(Clip clip) {
        this(clip, clip.moments());
    }

    /** @param moments also of another match */
    Lab(Clip clip, FloatArray moments) {
        this.clip = clip;
        this.moments = moments;
        var graph = new TaskGraph("lab").transferToDevice(DataTransferMode.FIRST_EXECUTION, moments, counts).transferToDevice(DataTransferMode.EVERY_EXECUTION, moved, cases, habits, size)
                .task("clear", Futures::clear, new KernelContext(), counts, CASES * Futures.ENDS)
                .task("play", Futures::play, new KernelContext(), moments, moved, cases, habits, size, counts)
                .transferToHost(DataTransferMode.EVERY_EXECUTION, counts);
        var grids = new GridScheduler();
        grid(grids, "lab.clear", CASES * Futures.ENDS);
        grid(grids, "lab.play", FUTURES);
        plan = new TornadoExecutionPlan(graph.snapshot());
        plan.withGridScheduler(grids);
    }

    private static void grid(GridScheduler grids, String task, int threads) {
        var grid = new WorkerGrid1D((threads + 63) / 64 * 64);
        grid.setLocalWork(64, 1, 1);
        grids.addWorkerGrid(task, grid);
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
        set(moves);
        for (int i = 0; i < tries.size(); i++) {
            set(i, tries.get(i));
        }
        int each = FUTURES / tries.size();
        size.set(0, tries.size());
        size.set(1, each * tries.size());
        long start = System.nanoTime();
        plan.execute();
        ms = (System.nanoTime() - start) / 1e6;
        var all = new ArrayList<Chance>();
        for (int i = 0; i < tries.size(); i++) {
            double goals = counts.get(i * Futures.ENDS + Futures.GOAL), shots = counts.get(i * Futures.ENDS + Futures.SHOT);
            all.add(new Chance(goals / each, (goals + shots) / each));
        }
        return all;
    }

    /** As it was, and with the changes. */
    List<Chance> compare(int frame, List<Move> moves) {
        return play(moves, List.of(new Try(frame, -1, 0, 0, false), new Try(frame, -1, 0, 0, true)));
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
        int end = Futures.future(moments, moved, cases, habits, 0, sample, film, 1);
        return new Film(new String[] {"GOAL", "SHOT", "LOST", "NOTHING"}[end], film.toHeapArray());
    }

    /** What the next try is made of. */
    FloatArray cases() {
        return cases;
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
