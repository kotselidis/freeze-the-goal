package demo.whatif;

import demo.whatif.Lab.Move;

/** The attack exactly as it was, but one player starts from another place: when could he have been at the ball? */
final class Reach {

    private static final double FAST = 7.8, PUSH = 6; // m/s, m/s2

    private static final double REACTS = 0.3, ARM = 0.9, KEEPER = 1.6; // s, m, m
    private static final double HIGH = 2.0; // m, no higher than this

    /** @param after s after the frozen moment, or -1 if never @param doing PASS, SHOT, or DUEL if an attacker has the ball @param who gets the pass, shoots, or has the ball, as a shirt number @param x,y where */
    record When(int player, double after, String doing, int who, double x, double y) {
    }

    private Reach() {
    }

    /** How far somebody gets who begins at rest, in m. */
    static double far(double seconds) {
        double t = Math.max(0, seconds - REACTS), full = FAST / PUSH;
        return t < full ? PUSH * t * t / 2 : PUSH * full * full / 2 + FAST * (t - full);
    }

    static When when(Clip clip, int frame, Move from) {
        double arm = from.player() == 0 ? KEEPER : ARM;
        for (int f = Math.max(frame, clip.won); f < clip.goal; f++) {
            double after = (f - frame) / (double) Clip.RATE;
            if (clip.ball(2, f) < HIGH && Math.hypot(clip.ball(0, f) - from.x(), clip.ball(1, f) - from.y()) - arm <= far(after)) {
                var pass = clip.passes.getLast();
                for (int i = clip.passes.size() - 1; i >= 0; i--) {
                    pass = f <= clip.passes.get(i).until() ? clip.passes.get(i) : pass;
                }
                boolean flies = f >= pass.at();
                int who = !flies || pass.to() < 0 ? pass.from() : pass.to();
                return new When(from.player(), after, !flies ? "DUEL" : pass.to() < 0 ? "SHOT" : "PASS", clip.data.players().get(who).number(), clip.ball(0, f), clip.ball(1, f));
            }
        }
        return new When(from.player(), -1, null, 0, 0, 0);
    }
}
