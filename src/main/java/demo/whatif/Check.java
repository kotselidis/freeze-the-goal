package demo.whatif;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

/** How good are the futures? The players learn from six matches and are tested on the seventh, for each of the seven. */
final class Check {

    private static final int N = Futures.PLAYERS, D = Futures.DEFENDERS;

    private Check() {
    }

    /** What is asked at each moment. */
    private static final String[] ASKED = {"a shot within 9 seconds", "the defenders win the ball within 4 seconds", "in the box or a shot within 4 seconds"};

    static void check(List<Tracking> matches) throws Exception {
        List<double[]> places = new ArrayList<>();
        List<Integer> of = new ArrayList<>(), block = new ArrayList<>();
        var tests = new ArrayList<Tracking.Test>();
        List<Lab.Chance> says = new ArrayList<>(), swapped = new ArrayList<>();
        double[] actions = new double[6];
        for (int out = 0; out < matches.size(); out++) {
            var test = matches.get(out);
            var others = new ArrayList<>(matches);
            others.remove(out);
            var brain = Training.learn(others, out + 1);
            int many = test.tests.size();
            var other = others.stream().flatMap(m -> m.tests.stream()).map(Tracking.Test::moment).toList();
            var moments = new FloatArray(2 * many * Futures.MOMENT);
            for (int i = 0; i < many; i++) {
                float[] m = test.tests.get(i).moment(), o = elsewhere(m, other);
                for (int k = 0; k < Futures.MOMENT; k++) {
                    moments.set(i * Futures.MOMENT + k, m[k]);
                    moments.set((many + i) * Futures.MOMENT + k, o[k]);
                }
                places.add(place(m[4 * N], m[4 * N + 1]));
                of.add(out);
                block.add(out * 100_000 + test.tests.get(i).frame() / 500);
            }
            tests.addAll(test.tests);
            int each = Lab.FUTURES / 1024;
            try (var lab = new Lab(new Clip("koeln-bayern"), moments, brain)) {
                for (int from = 0; from < 2 * many; from += each) {
                    var chances = lab.play(List.of(), IntStream.range(from, Math.min(2 * many, from + each)).mapToObj(i -> new Lab.Try(i, -1, 0, 0, false)).toList());
                    for (int i = 0; i < chances.size(); i++) {
                        (from + i < many ? says : swapped).add(chances.get(i));
                    }
                }
            }
            next(test, other, brain, actions);
        }
        System.out.printf("What the player on the ball does next, %.0f times: loss %.4f, with other defenders %.4f. When he loses the ball: chance %.3f, with other defenders %.3f, usually %.3f%n", actions[0], actions[1] / actions[0], actions[2] / actions[0], actions[3] / actions[5], actions[4] / actions[5], LOSES);
        for (int asked = 0; asked < ASKED.length; asked++) {
            int a = asked;
            int[] some = IntStream.range(0, tests.size()).filter(i -> a == 0 || tests.get(i).known() && (a == 1 || !Futures.box(tests.get(i).moment()[4 * N], tests.get(i).moment()[4 * N + 1]))).toArray();
            double[] p = Arrays.stream(some).mapToDouble(i -> chance(says.get(i), a)).toArray(), s = Arrays.stream(some).mapToDouble(i -> chance(swapped.get(i), a)).toArray();
            List<Boolean> real = Arrays.stream(some).mapToObj(i -> a == 0 ? tests.get(i).shot() : a == 1 ? tests.get(i).won() : tests.get(i).box()).toList();
            var blocks = Arrays.stream(some).mapToObj(block::get).toList();
            judge(ASKED[a], p, s, rule(Arrays.stream(some).mapToObj(places::get).toList(), real, Arrays.stream(some).mapToObj(of::get).toList()), real, blocks);
        }
    }

    private static double chance(Lab.Chance c, int asked) {
        return asked == 0 ? c.shot() : asked == 1 ? c.won() : c.box();
    }

    private static void judge(String asked, double[] p, double[] s, double[] rule, List<Boolean> real, List<Integer> block) {
        boolean[] y = new boolean[p.length];
        for (int i = 0; i < y.length; i++) {
            y[i] = real.get(i);
        }
        int[] all = IntStream.range(0, y.length).toArray();
        System.out.printf("%n%s, %d moments: futures %.1f %%, real %.1f %%%n", asked.toUpperCase(), y.length, 100 * mean(p), 100.0 * real.stream().filter(b -> b).count() / y.length);
        System.out.printf("Order: futures %.3f, simple rule %.3f, futures with the defenders of another moment %.3f%n", order(p, y, all), order(rule, y, all), order(s, y, all));
        System.out.printf("Loss: futures %.4f, simple rule %.4f, other defenders %.4f%n", loss(p, y, all), loss(rule, y, all), loss(s, y, all));
        compare("futures - rule", p, rule, y, block);
        compare("futures - other defenders", p, s, y, block);
        var sorted = Arrays.stream(all).boxed().sorted((a, b) -> Double.compare(p[a], p[b])).mapToInt(i -> i).toArray();
        double[] parts = {0, .2, .5, .8, .9, .97, 1};
        for (int i = 0; i + 1 < parts.length; i++) {
            int[] some = Arrays.copyOfRange(sorted, (int) (parts[i] * p.length), (int) (parts[i + 1] * p.length));
            System.out.printf("  says %.1f %%, real %.1f %% (%d)%n", 100 * Arrays.stream(some).mapToDouble(k -> p[k]).average().orElseThrow(), 100 * Arrays.stream(some).mapToDouble(k -> y[k] ? 1 : 0).average().orElseThrow(), some.length);
        }
    }

    private static double LOSES;

    /** How well they know what the player on the ball does next, when he does not just keep it. */
    private static void next(Tracking test, List<float[]> other, FloatArray brain, double[] sum) {
        double lost = 0, all = 0;
        for (var s : test.steps) {
            if (!s.known() || s.does() == Tracking.UNKNOWN || s.moment()[4 * N] < 0) {
                continue;
            }
            all++;
            lost += s.does() == Tracking.LOSES ? 1 : 0;
            double real = Training.chance(brain, s.moment(), s.does()), swapped = Training.chance(brain, elsewhere(s.moment(), other), s.does());
            sum[0]++;
            sum[1] -= Math.log(real);
            sum[2] -= Math.log(swapped);
            if (s.does() == Tracking.LOSES) {
                sum[3] += real;
                sum[4] += swapped;
                sum[5]++;
            }
        }
        LOSES += lost / all / 7;
    }

    /** The same attack, but with the ten defenders of a moment in another match when the ball was near the same place. */
    private static float[] elsewhere(float[] m, List<float[]> others) {
        float[] best = null;
        double least = 1e9;
        for (var o : others) {
            double far = Math.hypot(o[4 * N] - m[4 * N], Math.abs(o[4 * N + 1]) - Math.abs(m[4 * N + 1]));
            if (far < least) {
                least = far;
                best = o;
            }
        }
        var all = m.clone();
        int mirror = best[4 * N + 1] * m[4 * N + 1] < 0 ? -1 : 1;
        for (int p = 1; p < D; p++) {
            boolean gone = best[4 * p] <= -50.9f && best[4 * p + 1] >= 32.9f;
            for (int k = 0; k < 4; k++) {
                all[4 * p + k] = best[4 * p + k] * (k % 2 == 1 && !gone ? mirror : 1);
            }
        }
        return all;
    }

    private static double[] place(double x, double y) {
        double left = Math.max(0.1, 52.5 - x), far = Math.hypot(52.5 - x, y), side = Math.abs(y);
        return new double[] {1, x / 20, far / 20, side / 20, 3 * Math.atan2(7.32 * left, left * left + y * y - 13.3956), far * far / 400, side * side / 400};
    }

    /** The simple rule: only where the ball is. Fitted on the other matches. */
    private static double[] rule(List<double[]> places, List<Boolean> real, List<Integer> of) {
        int k = places.getFirst().length;
        double[] says = new double[places.size()];
        for (int out = 0; out <= of.getLast(); out++) {
            double[] w = new double[k];
            for (int round = 0; round < 40; round++) {
                double[][] h = new double[k][k + 1];
                for (int i = 0; i < k; i++) {
                    h[i][i] = 1;
                    h[i][k] = -w[i];
                }
                for (int i = 0; i < places.size(); i++) {
                    if (of.get(i) != out) {
                        double[] f = places.get(i);
                        double p = sure(f, w);
                        for (int a = 0; a < k; a++) {
                            h[a][k] += f[a] * ((real.get(i) ? 1 : 0) - p);
                            for (int b = 0; b < k; b++) {
                                h[a][b] += f[a] * f[b] * p * (1 - p);
                            }
                        }
                    }
                }
                for (int a = 0; a < k; a++) { // solve
                    for (int b = 0; b < k; b++) {
                        if (a != b) {
                            double part = h[b][a] / h[a][a];
                            for (int c = a; c <= k; c++) {
                                h[b][c] -= part * h[a][c];
                            }
                        }
                    }
                }
                for (int a = 0; a < k; a++) {
                    w[a] += h[a][k] / h[a][a];
                }
            }
            for (int i = 0; i < says.length; i++) {
                says[i] = of.get(i) == out ? sure(places.get(i), w) : says[i];
            }
        }
        return says;
    }

    private static double sure(double[] f, double[] w) {
        double sum = 0;
        for (int i = 0; i < f.length; i++) {
            sum += f[i] * w[i];
        }
        return 1 / (1 + Math.exp(-sum));
    }

    private static double mean(double[] of) {
        return Arrays.stream(of).average().orElseThrow();
    }

    /** How often a moment before a shot gets a higher number than another one. 0.5 is guessing. */
    private static double order(double[] p, boolean[] y, int[] some) {
        var sorted = Arrays.stream(some).boxed().sorted((a, b) -> Double.compare(p[a], p[b])).mapToInt(i -> i).toArray();
        double ranks = 0, yes = 0;
        for (int i = 0; i < sorted.length;) {
            int k = i;
            while (k < sorted.length && p[sorted[k]] == p[sorted[i]]) {
                k++;
            }
            for (int j = i; j < k; j++) {
                if (y[sorted[j]]) {
                    ranks += (i + k - 1) / 2.0;
                    yes++;
                }
            }
            i = k;
        }
        return (ranks / yes - (yes - 1) / 2) / (some.length - yes);
    }

    private static double loss(double[] p, boolean[] y, int[] some) {
        return Arrays.stream(some).mapToDouble(i -> -Math.log(Math.clamp(y[i] ? p[i] : 1 - p[i], 0.002, 1))).average().orElseThrow();
    }

    /** With whole pieces of the matches drawn again and again. */
    private static void compare(String name, double[] a, double[] b, boolean[] y, List<Integer> block) {
        var blocks = new HashMap<Integer, List<Integer>>();
        for (int i = 0; i < y.length; i++) {
            blocks.computeIfAbsent(block.get(i), k -> new ArrayList<>()).add(i);
        }
        var list = new ArrayList<>(blocks.values());
        var dice = new Random(2);
        double[] order = new double[1000], loss = new double[1000];
        for (int r = 0; r < 1000; r++) {
            int[] some = IntStream.range(0, list.size()).mapToObj(i -> list.get(dice.nextInt(list.size()))).flatMap(List::stream).mapToInt(i -> i).toArray();
            order[r] = order(a, y, some) - order(b, y, some);
            loss[r] = loss(b, y, some) - loss(a, y, some);
        }
        Arrays.sort(order);
        Arrays.sort(loss);
        System.out.printf("%s: order %+.3f to %+.3f, loss better by %+.4f to %+.4f%n", name, order[25], order[974], loss[25], loss[974]);
    }
}
