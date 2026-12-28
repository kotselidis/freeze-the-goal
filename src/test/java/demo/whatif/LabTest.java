package demo.whatif;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import demo.whatif.Lab.Move;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class LabTest {

    /** Four passes and a shot, as in the match. */
    @Test
    void knowsTheAttack() throws Exception {
        var clip = new Clip("J03WMX-2");
        var numbers = clip.passes.stream().map(p -> p.to() < 0 ? 0 : clip.data.players().get(p.to()).number()).toList();
        assertEquals(List.of(22, 7, 42, 0), numbers);
    }

    @Test
    void everyGoalIsAnAttackWithAShot() throws Exception {
        for (var name : Clip.all()) {
            var clip = new Clip(name);
            var last = clip.passes.getLast();
            System.out.printf("%s, %s: %d frames, won at %d, passes %s, goal at %d, ends at x %.1f y %.1f%n", clip.data.match(), clip.data.when(), clip.frames, clip.won,
                    clip.passes.stream().map(p -> clip.data.players().get(p.from()).number() + "@" + p.at()).toList(), clip.goal, clip.ball(0, clip.goal), clip.ball(1, clip.goal));
            assertTrue(clip.frames <= Lab.LONGEST);
            assertTrue(clip.won >= 0 && clip.won < last.at() - 25, "there is time to change something");
            assertTrue(clip.ball(0, clip.goal) > 51.5 && Math.abs(clip.ball(1, clip.goal)) < 3.8, "between the posts");
            assertTrue(clip.goal - last.at() < 60, "the shot goes straight in");
            for (int p = 0; p < Clip.PLAYERS; p++) {
                for (int f = 1; f < clip.frames; f++) {
                    assertTrue(Math.hypot(clip.speed(clip.data.x()[p], f), clip.speed(clip.data.y()[p], f)) < 11, "nobody runs so fast");
                }
            }
        }
    }

    @Test
    void javaAndTheGpuPlayTheSame() throws Exception {
        try (var lab = new Lab(new Clip("J03WMX-2"))) {
            for (var name : List.of("J03WMX-2", "J03WN1-1")) { // the second one with ten defenders
                lab.show(new Clip(name));
                for (int f = lab.clip.won; f < lab.clip.passes.getLast().at(); f += 40) {
                    var gpu = lab.compare(f, List.of()).get(0);
                    int many = 4_000;
                    lab.set(0, new Lab.Try(f, -1, 0, 0, false));
                    var java = lab.inJava(0, many);
                    System.out.printf("%s %4.1f s: goal %.1f %% on the GPU, %.1f %% in Java; ball won %.0f %%, %.0f %%%n", name, f / 25.0, 100 * gpu.goal(), 100 * java.goal(), 100 * gpu.won(), 100 * java.won());
                    assertEquals(java.goal(), gpu.goal(), 5 * Math.sqrt(java.goal() / many) + 1e-4);
                    assertEquals(java.won(), gpu.won(), 5 * Math.sqrt(java.won() / many) + 1e-4);
                }
            }
            System.out.printf("The futures take %.0f ms%n", lab.ms);
        }
    }

    /** In every goal. */
    @Test
    void whereTheDefendersStandCounts() throws Exception {
        int moments = 0, closer = 0, further = 0;
        try (var lab = new Lab(new Clip("J03WMX-2"))) {
            for (var name : Clip.all()) {
                var clip = new Clip(name);
                lab.show(clip);
                int shot = clip.passes.getLast().at();
                for (int f : new int[] {shot - 60, shot - 25}) {
                    int frame = Math.max(clip.won, f);
                    double was = lab.compare(frame, List.of()).get(1).won();
                    var fix = lab.best(frame, List.of());
                    double now = lab.compare(frame, List.of(new Move(fix.player(), fix.x(), fix.y()))).get(1).won(), near = lab.compare(frame, moved(clip, frame, -4)).get(1).won(), far = lab.compare(frame, moved(clip, frame, 8)).get(1).won();
                    System.out.printf("%s %4.1f s: ball won %.0f %%; number %d, %.1f m: %.0f %%; four closer: %.0f %%, further away: %.0f %%%n", name, frame / 25.0, 100 * was, clip.data.players().get(fix.player()).number(), fix.far(), 100 * now, 100 * near, 100 * far);
                    assertTrue(clip.plays(fix.player()));
                    assertTrue(now > was);
                    moments++;
                    closer += near > was ? 1 : 0;
                    further += far < was ? 1 : 0;
                }
            }
        }
        System.out.printf("Of %d moments: closer defenders win it more often in %d, defenders further away less often in %d%n", moments, closer, further);
        assertTrue(further >= 0.8 * moments);
        assertTrue(closer >= 0.66 * moments); // when the ball is in the air, four players running to it leave others free
    }

    /** The four defenders next to the ball, some metres further away from it. */
    private static List<Move> moved(Clip clip, int f, double by) {
        double bx = clip.ball(0, f), y = clip.ball(1, f);
        return IntStream.range(1, Futures.DEFENDERS).filter(clip::plays).boxed().sorted(Comparator.comparingDouble(p -> Math.hypot(clip.x(p, f) - bx, clip.y(p, f) - y))).limit(4).map(p -> {
            double far = Math.hypot(clip.x(p, f) - bx, clip.y(p, f) - y), part = Math.max(1.5, far + by) / far;
            return new Move(p, bx + (clip.x(p, f) - bx) * part, y + (clip.y(p, f) - y) * part);
        }).toList();
    }

    @Test
    void nobodyIsFasterThanHeCan() throws Exception {
        assertEquals(0, Reach.far(0.3), 1e-9);
        assertEquals(5.07 + 7.8, Reach.far(0.3 + 1.3 + 1), 0.01);
        var clip = new Clip("J03WMX-2");
        int f = clip.passes.get(2).at(); // the last pass: who stands on its way is at the ball
        double x = (clip.ball(0, f + 3) + clip.ball(0, f + 4)) / 2, y = (clip.ball(1, f + 3) + clip.ball(1, f + 4)) / 2;
        assertEquals("PASS", Reach.when(clip, f, new Move(1, x, y)).doing());
        assertEquals(-1, Reach.when(clip, f, new Move(1, -40, 30)).after());
    }
}
