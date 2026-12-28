package demo.whatif;

import ai.beestream.jitnn.F;
import ai.beestream.jitnn.Tensor;
import ai.beestream.jitnn.nn.Linear;
import ai.beestream.jitnn.nn.Sequential;
import ai.beestream.jitnn.nn.Tanh;
import ai.beestream.jitnn.nn.optim.Adam;
import demo.whatif.Tracking.Step;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import tools.jackson.databind.ObjectMapper;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

/** The players watch whole matches and learn from them. jitNN trains them on the GPU. */
final class Training {

    private static final int N = Futures.PLAYERS, D = Futures.DEFENDERS;
    private static final int BATCH = 2048, ROUNDS = 3, BALL_BATCH = 1024, BALL_ROUNDS = 14;

    private final FloatArray brain = new FloatArray(Brain.NUMBERS);
    private final Random dice;

    private Training(long seed) {
        dice = new Random(seed);
    }

    static FloatArray learn(List<Tracking> matches, long seed) {
        var training = new Training(seed);
        var steps = matches.stream().flatMap(m -> m.steps.stream()).toList();
        training.run(steps.stream().filter(s -> s.known() && s.next() != null && s.moment()[4 * N] > -25).toList(), seed);
        training.ball(steps.stream().filter(s -> s.known() && s.does() != Tracking.UNKNOWN && s.moment()[4 * N] > -15).toList(), seed);
        training.flights(matches);
        return training.brain;
    }

    /** One of the moments, taken apart. @param mirror 1 or -1 */
    private record View(float[] px, float[] py, float[] vx, float[] vy, float bx, float by, float bu, float bv, int with, float flies, float age, float line) {
        static View of(float[] m, int mirror) {
            var v = new float[4][N];
            for (int p = 0; p < N; p++) {
                v[0][p] = m[4 * p];
                v[1][p] = m[4 * p + 1] * (m[4 * p] <= -50.9f && m[4 * p + 1] >= 32.9f ? 1 : mirror);
                v[2][p] = m[4 * p + 2];
                v[3][p] = m[4 * p + 3] * mirror;
            }
            int b = 4 * N;
            return new View(v[0], v[1], v[2], v[3], m[b], m[b + 1] * mirror, m[b + 2], m[b + 3] * mirror, (int) m[b + 4], m[b + 5], m[b + 6], Brain.line(v[0]));
        }

        void runner(int p, float[] see) {
            Brain.runner(p, px, py, vx, vy, bx, by, bu, bv, with, flies, line, new float[7], new int[7], see);
        }
    }

    /** How they run: from what each sees to how his speed changes in a fifth of a second. */
    private void run(List<Step> steps, long seed) {
        int many = 2 * steps.size(); // each also mirrored
        var sees = new float[many][];
        var turns = new float[many][];
        IntStream.range(0, many).parallel().forEach(i -> {
            var s = steps.get(i / 2);
            var view = View.of(s.moment(), i % 2 == 0 ? 1 : -1);
            sees[i] = new float[N * Brain.SEES];
            turns[i] = new float[2 * N];
            var see = new float[Brain.SEES];
            for (int p = 0; p < N; p++) {
                view.runner(p, see);
                System.arraycopy(see, 0, sees[i], p * Brain.SEES, Brain.SEES);
                turns[i][2 * p] = Math.clamp(s.next()[2 * p] - view.vx[p], -3, 3);
                turns[i][2 * p + 1] = Math.clamp(s.next()[2 * p + 1] * (i % 2 == 0 ? 1 : -1) - view.vy[p], -3, 3);
            }
        });
        for (int k = 0; k < Brain.SEES; k++) {
            int at = k;
            double mean = Arrays.stream(sees).parallel().mapToDouble(s -> IntStream.range(0, N).mapToDouble(p -> s[p * Brain.SEES + at]).sum()).sum() / N / many;
            double spread = Arrays.stream(sees).parallel().mapToDouble(s -> IntStream.range(0, N).mapToDouble(p -> Math.pow(s[p * Brain.SEES + at] - mean, 2)).sum()).sum() / N / many;
            brain.set(Brain.USUAL + k, (float) mean);
            brain.set(Brain.SPREAD + k, (float) Math.sqrt(spread) + 0.05f);
        }
        for (int kind = 0; kind < 2; kind++) {
            Linear a = new Linear(Brain.SEES, Brain.CELLS, seed * 10 + kind), b = new Linear(Brain.CELLS, Brain.CELLS, seed * 10 + 2 + kind), c = new Linear(Brain.CELLS, 2, seed * 10 + 4 + kind);
            try (var net = new Sequential(a, new Tanh(), b, new Tanh(), c)) {
                var teacher = Adam.adamW(net.parameters(), 0.003f, 1e-4f);
                float[] x = new float[BATCH * Brain.SEES], y = new float[BATCH * 2];
                int lessons = ROUNDS * many * D / BATCH;
                double wrong = 0, all = 0;
                for (int lesson = 0; lesson < lessons + 50; lesson++) { // the last ones only to see how good they are
                    for (int i = 0; i < BATCH; i++) {
                        int m, p;
                        do {
                            m = dice.nextInt(many);
                            p = kind * D + dice.nextInt(D);
                        } while (steps.get(m / 2).moment()[4 * p] <= -50.9f && steps.get(m / 2).moment()[4 * p + 1] >= 32.9f);
                        for (int k = 0; k < Brain.SEES; k++) {
                            x[i * Brain.SEES + k] = (sees[m][p * Brain.SEES + k] - brain.get(Brain.USUAL + k)) / brain.get(Brain.SPREAD + k);
                        }
                        y[2 * i] = turns[m][2 * p];
                        y[2 * i + 1] = turns[m][2 * p + 1];
                    }
                    var loss = F.mseLoss(net.forward(Tensor.of(x, BATCH, Brain.SEES)), Tensor.of(y, BATCH, 2));
                    if (lesson < lessons) {
                        loss.backward();
                        teacher.setLearningRate(0.003f * (1 - lesson / (float) lessons) + 1e-5f);
                        teacher.step();
                        loss.item(); // jitNN works now, and not on all lessons at the end
                        teacher.zeroGrad();
                    } else {
                        wrong += loss.item() / 50;
                        for (float v : y) {
                            all += v * v / y.length / 50;
                        }
                    }
                }
                int at = kind * Brain.RUNNER;
                write(a, at);
                write(b, at + Brain.SECOND);
                write(c, at + Brain.THIRD);
                brain.set(Brain.CHANCE + 2 * kind, (float) Math.sqrt(wrong));
                brain.set(Brain.CHANCE + 2 * kind + 1, (float) Math.sqrt(wrong));
                System.out.printf("  %s: %d lessons, explain %.0f %% of the changes of speed%n", kind == 0 ? "defenders" : "attackers", lessons, 100 * (1 - wrong / all));
            }
        }
    }

    private void write(Linear layer, int at) {
        float[] weight = layer.weight().toFloatArray(), bias = layer.bias().toFloatArray();
        int sees = weight.length / bias.length;
        for (int c = 0; c < bias.length; c++) {
            for (int k = 0; k < sees; k++) {
                brain.set(at + c * (sees + 1) + k, weight[c * sees + k]);
            }
            brain.set(at + c * (sees + 1) + sees, bias[c]);
        }
    }

    /** What they do with the ball: keep it, pass to one of ten, lose it or shoot. */
    private void ball(List<Step> steps, long seed) {
        int many = steps.size();
        var owns = new float[many][];
        var mates = new float[many][];
        IntStream.range(0, many).parallel().forEach(i -> {
            var v = View.of(steps.get(i).moment(), 1);
            float[] lanes = new float[2 * D], see = new float[Brain.PASS_SEES];
            owns[i] = new float[Brain.BALL_SEES];
            mates[i] = new float[D * Brain.PASS_SEES];
            Brain.ball(v.px, v.py, v.vx, v.vy, v.bx, v.by, v.with, v.age, v.line, lanes, owns[i]);
            for (int j = 0; j < D; j++) {
                Brain.mate(j, v.px, v.py, v.vx, v.vy, v.with, v.line, lanes, owns[i], see);
                System.arraycopy(see, 0, mates[i], j * Brain.PASS_SEES, Brain.PASS_SEES);
            }
        });
        Linear[] in = {new Linear(Brain.PASS_SEES, Brain.PASS_CELLS, seed * 10 + 6), new Linear(Brain.BALL_SEES, Brain.LOST_CELLS, seed * 10 + 7), new Linear(Brain.SHOT_SEES, Brain.SHOT_CELLS, seed * 10 + 8)};
        Linear[] out = {new Linear(Brain.PASS_CELLS, 1, seed * 10 + 9), new Linear(Brain.LOST_CELLS, 1, seed * 10 + 10), new Linear(Brain.SHOT_CELLS, 1, seed * 10 + 11)};
        float[] rare = {-4, -3, -6}, forget = {1e-3f, 1e-3f, 3e-3f};
        var nets = new Sequential[3];
        var teachers = new Adam[3];
        for (int i = 0; i < 3; i++) {
            out[i].bias().copyFrom(new float[] {rare[i]});
            nets[i] = new Sequential(in[i], new Tanh(), out[i]);
            teachers[i] = Adam.adamW(nets[i].parameters(), 0.006f, forget[i]);
        }
        int lessons = BALL_ROUNDS * many / BALL_BATCH, shots = 0;
        float[] mate = new float[BALL_BATCH * D * Brain.PASS_SEES], own = new float[BALL_BATCH * Brain.BALL_SEES], shot = new float[BALL_BATCH * Brain.SHOT_SEES], nobody = new float[BALL_BATCH * D], see = new float[Brain.SHOT_SEES];
        int[] does = new int[BALL_BATCH];
        double sum = 0;
        for (int lesson = 0; lesson < lessons; lesson++) {
            for (int i = 0; i < BALL_BATCH; i++) {
                int s = dice.nextInt(many);
                System.arraycopy(mates[s], 0, mate, i * D * Brain.PASS_SEES, D * Brain.PASS_SEES);
                System.arraycopy(owns[s], 0, own, i * Brain.BALL_SEES, Brain.BALL_SEES);
                Brain.shooter(owns[s], see);
                System.arraycopy(see, 0, shot, i * Brain.SHOT_SEES, Brain.SHOT_SEES);
                for (int j = 0; j < D; j++) {
                    nobody[i * D + j] = (int) steps.get(s).moment()[4 * N + 4] == D + j ? -40 : 0; // he cannot pass to himself
                }
                does[i] = steps.get(s).does();
            }
            var pass = nets[0].forward(Tensor.of(mate, BALL_BATCH * D, Brain.PASS_SEES)).reshape(BALL_BATCH, D).add(Tensor.of(nobody, BALL_BATCH, D));
            var all = Tensor.cat(1, Tensor.zeros(BALL_BATCH, 1), pass, nets[1].forward(Tensor.of(own, BALL_BATCH, Brain.BALL_SEES)), nets[2].forward(Tensor.of(shot, BALL_BATCH, Brain.SHOT_SEES)));
            var loss = F.crossEntropy(all, Tensor.of(does, BALL_BATCH));
            loss.backward();
            for (var t : teachers) {
                t.setLearningRate(0.006f * (1 - lesson / (float) lessons) + 1e-5f);
                t.step();
            }
            double wrong = loss.item();
            sum += lesson >= lessons - 25 ? wrong / 25 : 0;
            for (var t : teachers) {
                t.zeroGrad();
            }
        }
        for (var s : steps) {
            shots += s.does() == Tracking.SHOOTS ? 1 : 0;
        }
        System.out.printf("  on the ball: %d steps, %d shots, loss %.3f%n", many, shots, sum);
        int[] first = {Brain.PASS, Brain.LOST, Brain.SHOT}, last = {Brain.PASS_OUT, Brain.LOST_OUT, Brain.SHOT_OUT};
        for (int i = 0; i < 3; i++) {
            write(in[i], first[i]);
            write(out[i], last[i]);
            nets[i].close();
        }
    }

    /** How likely it was that the player on the ball does this. */
    static double chance(FloatArray brain, float[] moment, int does) {
        var v = View.of(moment, 1);
        float[] lanes = new float[2 * D], own = new float[Brain.BALL_SEES], see = new float[Brain.PASS_SEES], shot = new float[Brain.SHOT_SEES];
        Brain.ball(v.px, v.py, v.vx, v.vy, v.bx, v.by, v.with, v.age, v.line, lanes, own);
        double[] wants = new double[Tracking.SHOOTS + 1];
        wants[0] = 1;
        for (int j = 0; j < D; j++) {
            Brain.mate(j, v.px, v.py, v.vx, v.vy, v.with, v.line, lanes, own, see);
            wants[j + 1] = D + j == v.with ? 0 : Math.exp(Brain.ask(brain, Brain.PASS, Brain.PASS_OUT, Brain.PASS_SEES, Brain.PASS_CELLS, see));
        }
        wants[Tracking.LOSES] = Math.exp(Brain.ask(brain, Brain.LOST, Brain.LOST_OUT, Brain.BALL_SEES, Brain.LOST_CELLS, own));
        Brain.shooter(own, shot);
        wants[Tracking.SHOOTS] = Math.exp(Brain.ask(brain, Brain.SHOT, Brain.SHOT_OUT, Brain.SHOT_SEES, Brain.SHOT_CELLS, shot));
        return Math.max(1e-6, wants[does] / Arrays.stream(wants).sum());
    }

    /** How long passes take, by how far they go. */
    private void flights(List<Tracking> matches) {
        double n = 0, d = 0, t = 0, dd = 0, dt = 0;
        for (var m : matches) {
            for (int i = 0; i < m.steps.size(); i++) {
                var s = m.steps.get(i);
                if (s.does() < 1 || s.does() > D || !s.known()) {
                    continue;
                }
                int k = i + 1;
                while (k < m.steps.size() && m.steps.get(k).known() && m.steps.get(k).moment()[4 * N + 5] > 0.5f) {
                    k++;
                }
                if (k < m.steps.size() && m.steps.get(k).known() && m.steps.get(k).frame() - s.frame() == (k - i) * Tracking.EVERY) {
                    var to = m.steps.get(k).moment();
                    int who = 4 * (int) to[4 * N + 4];
                    double far = Math.hypot(to[who] - s.moment()[4 * N], to[who + 1] - s.moment()[4 * N + 1]), time = (k - i) * Futures.STEP;
                    n++;
                    d += far;
                    t += time;
                    dd += far * far;
                    dt += far * time;
                }
            }
        }
        double each = (n * dt - d * t) / (n * dd - d * d);
        brain.set(Brain.FLIGHT, (float) ((t - each * d) / n));
        brain.set(Brain.FLIGHT + 1, (float) each);
    }

    public static void main(String[] args) throws Exception {
        Main.prepareGpu();
        var matches = new ArrayList<Tracking>();
        try (var folders = Files.list(Path.of(args[0]))) {
            for (var folder : folders.filter(Files::isDirectory).sorted().toList()) {
                var m = new Tracking(folder);
                System.out.printf("%s: %d spells on the ball, %d shots, %d steps, %d moments to test, %.1f %% before a shot%n", m.name, m.spells, m.shots, m.steps.size(), m.tests.size(), 100.0 * m.tests.stream().filter(Tracking.Test::shot).count() / m.tests.size());
                matches.add(m);
            }
        }
        if (args.length > 1 && args[1].equals("check")) {
            Check.check(matches);
        } else {
            var data = Path.of("src/main/resources/data");
            Files.createDirectories(data.resolve("players"));
            Files.createDirectories(data.resolve("goals"));
            var names = new ArrayList<String>();
            for (int out = 0; out < matches.size(); out++) { // for each match players who have not seen it
                var match = matches.get(out);
                var others = new ArrayList<>(matches);
                others.remove(out);
                var brain = learn(others, out + 1);
                var bytes = ByteBuffer.allocate(4 * Brain.NUMBERS);
                for (int i = 0; i < Brain.NUMBERS; i++) {
                    bytes.putFloat(brain.get(i));
                }
                Files.write(data.resolve("players/" + match.name + ".bin"), bytes.array());
                for (int i = match.goals.size() - 1; i >= 0; i--) { // the last one first
                    names.add(match.name + "-" + (i + 1));
                    Files.write(data.resolve("goals/" + names.getLast() + ".json"), new ObjectMapper().writeValueAsBytes(match.goals.get(i)));
                }
            }
            Files.write(data.resolve("goals.txt"), names);
        }
    }
}
