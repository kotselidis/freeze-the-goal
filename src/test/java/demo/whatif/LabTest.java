package demo.whatif;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import demo.whatif.Lab.Move;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

class LabTest {

    /** Four passes and a shot, as in the match. */
    @Test
    void knowsTheAttack() throws Exception {
        var clip = new Clip("koeln-bayern");
        var numbers = clip.passes.stream().map(p -> p.to() < 0 ? 0 : clip.data.players().get(p.to()).number()).toList();
        assertEquals(List.of(22, 7, 42, 0), numbers);
        assertEquals(12.6, clip.goal / (double) Clip.RATE, 0.2);
        for (int p = 0; p < Clip.PLAYERS; p++) {
            for (int f = 1; f < clip.frames; f++) {
                assertTrue(Math.hypot(clip.speed(clip.data.x()[p], f), clip.speed(clip.data.y()[p], f)) < 11, "nobody runs so fast");
            }
        }
    }

    @Test
    void javaAndTheGpuPlayTheSame() throws Exception {
        var clip = new Clip("koeln-bayern");
        try (var lab = new Lab(clip)) {
            double shots = 0;
            int moments = 0;
            for (int f = clip.won; f < clip.passes.getLast().at(); f += 25) {
                var gpu = lab.compare(f, List.of()).get(0);
                int many = 40_000;
                lab.set(0, new Lab.Try(f, -1, 0, 0, false));
                var none = new FloatArray(3 * Futures.PLAYERS);
                long[] ends = new long[Futures.ENDS];
                IntStream.range(0, many).parallel().map(i -> Futures.future(lab.moments, none, lab.cases(), lab.habits, 0, i, lab.moments, 0)).boxed().toList().forEach(e -> ends[e]++);
                double goal = ends[0] / (double) many, shot = (ends[0] + ends[1]) / (double) many;
                System.out.printf("%4.1f s: goal %.1f %% on the GPU, %.1f %% in Java; shot %.0f %%, %.0f %%%n", f / 25.0, 100 * gpu.goal(), 100 * goal, 100 * gpu.shot(), 100 * shot);
                assertEquals(goal, gpu.goal(), 5 * Math.sqrt(goal / many) + 1e-4);
                assertEquals(shot, gpu.shot(), 5 * Math.sqrt(shot / many) + 1e-4);
                shots += gpu.shot();
                moments++;
            }
            System.out.printf("A million futures take %.0f ms. On average %.0f %% end in a shot%n", lab.ms, 100 * shots / moments);
            assertTrue(shots / moments > 0.05 && shots / moments < 0.4);
        }
    }

    @Test
    void theBestChangeHelpsAndAHoleHurts() throws Exception {
        var clip = new Clip("koeln-bayern");
        try (var lab = new Lab(clip)) {
            for (int f : new int[] {100, 160, 241, 270}) {
                double was = lab.compare(f, List.of()).get(1).goal();
                var fix = lab.best(f, List.of());
                double now = lab.compare(f, List.of(new Move(fix.player(), fix.x(), fix.y()))).get(1).goal();
                System.out.printf("%4.1f s: number %d, %.1f m: %.2f %% instead of %.2f %%%n", f / 25.0, clip.data.players().get(fix.player()).number(), fix.far(), 100 * now, 100 * was);
                assertTrue(now < was);
                var gone = IntStream.of(1, 3, 6, 8).mapToObj(p -> new Move(p, -40, 30)).toList();
                assertTrue(lab.compare(f, gone).get(1).goal() > was, "without four defenders there are more goals");
            }
        }
    }

    @Test
    void nobodyIsFasterThanHeCan() throws Exception {
        assertEquals(0, Reach.far(0.3), 1e-9);
        assertEquals(5.07 + 7.8, Reach.far(0.3 + 1.3 + 1), 0.01);
        var clip = new Clip("koeln-bayern");
        int f = clip.passes.get(2).at(); // the last pass: who stands on its way is at the ball
        double x = (clip.ball(0, f + 3) + clip.ball(0, f + 4)) / 2, y = (clip.ball(1, f + 3) + clip.ball(1, f + 4)) / 2;
        assertEquals("PASS", Reach.when(clip, f, new Move(1, x, y)).doing());
        assertEquals(-1, Reach.when(clip, f, new Move(1, -40, 30)).after());
    }
}
