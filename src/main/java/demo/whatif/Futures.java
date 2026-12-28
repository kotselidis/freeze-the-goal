package demo.whatif;

import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.math.TornadoMath;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/** What could happen next. Each thread of the GPU plays one future of the attack, five steps a second: everybody runs, and the player on the ball keeps it, passes, loses it or shoots, as he learned it from real matches. */
final class Futures {

    static final int PLAYERS = 22, DEFENDERS = 11; // the first is the goalkeeper
    static final int MOMENT = 4 * PLAYERS + 7; // of each player place and speed; ball: place, speed, who has it or gets it, whether it is on its way, for how long he has it
    static final int CASE = 6; // which moment, who is tried elsewhere or -1, x, y, whether the visitor's changes count
    static final int GOAL = 0, SHOT = 1, LOST = 2, NOTHING = 3;

    static final float STEP = 0.2f, LENGTH = 52.5f, WIDTH = 34f, POST = 3.66f; // s, m
    static final int STEPS = 45; // 9 s
    static final int SOON = 20; // steps, 4 s
    static final int ENDS = 4; // of each future the chance of a goal, of a shot, that the defenders soon win the ball, that it is soon in the box
    static final float FAST = 9f; // m/s

    private Futures() {
    }

    /** @param moved place of each player where the visitor put him, after 1 if he did @param cases what to try @param size how many cases, how many futures @param ends gets the chances of each future */
    static void play(KernelContext gpu, FloatArray moments, FloatArray moved, FloatArray cases, FloatArray brain, IntArray size, FloatArray ends) {
        int id = gpu.globalIdx;
        if (id < size.get(1)) {
            future(moments, moved, cases, brain, id % size.get(0), id / size.get(0), ends, ENDS * id, 0);
        }
    }

    /** A number from 0 to 1, always the same for the same two numbers. */
    static float dice(int id, int throwing) {
        int a = id * 1664525 + throwing * 1013904223 + 374761393;
        a = (a ^ (a >>> 15)) * 668265263;
        a = (a ^ (a >>> 13)) * 1274126177;
        a = (a ^ (a >>> 16)) & 0xFFFFFF;
        return a / 16777216f;
    }

    /** The penalty area. */
    static boolean box(float x, float y) {
        return x > LENGTH - 16.5f && TornadoMath.abs(y) < 20.16f;
    }

    /** How likely a shot from here is a goal: from the 130 shots with a foot in seven matches. @param before defenders in the way */
    static float shot(float x, float y, float before) {
        float left = LENGTH - x;
        float far = TornadoMath.sqrt(left * left + y * y);
        float angle = TornadoMath.atan2(2f * POST * TornadoMath.max(0.1f, left), left * left + y * y - POST * POST);
        float odds = -2.8531f - 0.0269f * far + 4.2785f * angle - 0.5331f * before;
        return 1f / (1f + TornadoMath.exp(-odds));
    }

    /**
     * One future. The same code runs in Java. A future does not end with a lost ball or a shot: it goes on, and counts less and less, so that few futures already say much.
     * @param sample the same number is the same luck, in every case @param out gets the chances from place at; or, if filming is 1, place of everybody and the ball for each step
     * @return how it ends, if filming is 1
     */
    static int future(FloatArray moments, FloatArray moved, FloatArray cases, FloatArray brain, int kase, int sample, FloatArray out, int at, int filming) {
        float[] px = new float[PLAYERS];
        float[] py = new float[PLAYERS];
        float[] vx = new float[PLAYERS];
        float[] vy = new float[PLAYERS];
        float[] ax = new float[PLAYERS];
        float[] ay = new float[PLAYERS];
        float[] see = new float[Brain.SEES];
        float[] own = new float[Brain.BALL_SEES];
        float[] one = new float[Brain.CELLS];
        float[] two = new float[Brain.CELLS];
        float[] near = new float[7];
        int[] who = new int[7];
        float[] lanes = new float[PLAYERS];
        float[] wants = new float[DEFENDERS + 1];
        int moment = (int) cases.get(kase * CASE) * MOMENT;
        int tried = (int) cases.get(kase * CASE + 1);
        for (int p = 0; p < PLAYERS; p++) {
            px[p] = moments.get(moment + 4 * p);
            py[p] = moments.get(moment + 4 * p + 1);
            vx[p] = moments.get(moment + 4 * p + 2);
            vy[p] = moments.get(moment + 4 * p + 3);
            if (cases.get(kase * CASE + 4) > 0.5f && moved.get(3 * p) > 0.5f) {
                px[p] = moved.get(3 * p + 1);
                py[p] = moved.get(3 * p + 2);
            }
            if (p == tried) {
                px[p] = cases.get(kase * CASE + 2);
                py[p] = cases.get(kase * CASE + 3);
            }
        }
        int ball = moment + 4 * PLAYERS;
        float bx = moments.get(ball);
        float by = moments.get(ball + 1);
        float bu = moments.get(ball + 2);
        float bv = moments.get(ball + 3);
        int with = (int) moments.get(ball + 4);
        float age = moments.get(ball + 6);
        float left = 0f; // s until the pass arrives
        if (moments.get(ball + 5) > 0.5f) {
            float dx = px[with] - bx;
            float dy = py[with] - by;
            left = TornadoMath.max(STEP, brain.get(Brain.FLIGHT + 1) * TornadoMath.sqrt(dx * dx + dy * dy));
        }
        float counts = 1f;
        float shots = 0f;
        float goals = 0f;
        float won = 0f;
        float box = 0f;
        int there = 0;
        int end = -1;
        for (int step = 0; step < STEPS && end < 0; step++) {
            int luck = step * 64;
            float line = Brain.line(px);
            if (left <= 0f) {
                Brain.ball(px, py, vx, vy, bx, by, with, age, line, lanes, own);
                float sum = 1f; // to keep it
                wants[0] = 1f;
                for (int j = 0; j < DEFENDERS; j++) {
                    float w = 0f;
                    if (DEFENDERS + j != with) {
                        Brain.mate(j, px, py, vx, vy, with, line, lanes, own, see);
                        w = TornadoMath.exp(TornadoMath.min(12f, Brain.ask(brain, Brain.PASS, Brain.PASS_OUT, Brain.PASS_SEES, Brain.PASS_CELLS, see)));
                    }
                    wants[j + 1] = w;
                    sum += w;
                }
                float lost = TornadoMath.exp(TornadoMath.min(12f, Brain.ask(brain, Brain.LOST, Brain.LOST_OUT, Brain.BALL_SEES, Brain.LOST_CELLS, own)));
                Brain.shooter(own, see);
                float shoots = TornadoMath.exp(TornadoMath.min(12f, Brain.ask(brain, Brain.SHOT, Brain.SHOT_OUT, Brain.SHOT_SEES, Brain.SHOT_CELLS, see)));
                float all = sum + lost + shoots;
                float in = shot(px[with], py[with], own[11] * 2f);
                if (filming == 1) {
                    float d = dice(sample, luck + 60) * all;
                    if (d < shoots) {
                        end = dice(sample, luck + 61) < in ? GOAL : SHOT;
                    } else if (d < shoots + lost) {
                        end = LOST;
                    }
                }
                shots += counts * shoots / all;
                if (step < SOON) {
                    won += counts * lost / all;
                    if (there == 0 && box(px[with], py[with])) {
                        there = 1;
                        box += counts;
                    }
                    if (there == 0) {
                        box += counts * shoots / all;
                    }
                }
                goals += counts * shoots / all * in;
                counts = counts * sum / all;
                float d = dice(sample, luck + 62) * sum;
                int to = -1;
                for (int j = 0; j <= DEFENDERS; j++) {
                    if (to < 0 && d < wants[j]) {
                        to = j;
                    }
                    d -= wants[j];
                }
                if (to > 0 && end < 0) {
                    with = DEFENDERS + to - 1;
                    float dx = px[with] - bx;
                    float dy = py[with] - by;
                    left = TornadoMath.max(STEP, brain.get(Brain.FLIGHT) + brain.get(Brain.FLIGHT + 1) * TornadoMath.sqrt(dx * dx + dy * dy) + 0.3f * (dice(sample, luck + 63) - 0.5f));
                    age = 0f;
                } else {
                    age += STEP;
                }
            }
            float flying = left > 0f ? 1f : 0f;
            for (int p = 0; p < PLAYERS; p++) {
                Brain.runner(p, px, py, vx, vy, bx, by, bu, bv, with, flying, line, near, who, see);
                for (int k = 0; k < Brain.SEES; k++) {
                    see[k] = (see[k] - brain.get(Brain.USUAL + k)) / brain.get(Brain.SPREAD + k);
                }
                int kind = p < DEFENDERS ? 0 : 1;
                int from = kind * Brain.RUNNER;
                for (int c = 0; c < Brain.CELLS; c++) {
                    one[c] = TornadoMath.tanh(Brain.cell(brain, from + c * (Brain.SEES + 1), see, Brain.SEES));
                }
                for (int c = 0; c < Brain.CELLS; c++) {
                    two[c] = TornadoMath.tanh(Brain.cell(brain, from + Brain.SECOND + c * (Brain.CELLS + 1), one, Brain.CELLS));
                }
                float much = TornadoMath.sqrt(-2f * TornadoMath.log(1f - dice(sample, luck + 2 * p)));
                float turn = 6.2831853f * dice(sample, luck + 2 * p + 1);
                ax[p] = Brain.cell(brain, from + Brain.THIRD, two, Brain.CELLS) + brain.get(Brain.CHANCE + 2 * kind) * much * TornadoMath.cos(turn);
                ay[p] = Brain.cell(brain, from + Brain.THIRD + Brain.CELLS + 1, two, Brain.CELLS) + brain.get(Brain.CHANCE + 2 * kind + 1) * much * TornadoMath.sin(turn);
            }
            for (int p = 0; p < PLAYERS; p++) {
                if (px[p] > -50.9f || py[p] < 32.9f) {
                    float ux = vx[p] + ax[p];
                    float uy = vy[p] + ay[p];
                    float slow = TornadoMath.min(1f, FAST / TornadoMath.max(0.001f, TornadoMath.sqrt(ux * ux + uy * uy)));
                    px[p] += (vx[p] + ux * slow) / 2f * STEP;
                    py[p] += (vy[p] + uy * slow) / 2f * STEP;
                    vx[p] = ux * slow;
                    vy[p] = uy * slow;
                }
            }
            float nx = px[with] + vx[with] * 0.1f;
            float ny = py[with] + vy[with] * 0.1f;
            if (left > 0f) {
                float ahead = 0.5f * TornadoMath.max(0f, left - STEP);
                float part = TornadoMath.min(1f, STEP / left);
                nx = bx + (px[with] + vx[with] * ahead - bx) * part;
                ny = by + (py[with] + vy[with] * ahead - by) * part;
                left = left - STEP < 0.05f ? 0f : left - STEP;
            }
            bu = (nx - bx) / STEP;
            bv = (ny - by) / STEP;
            bx = nx;
            by = ny;
            if (filming == 1) {
                int to = step * (2 * PLAYERS + 2);
                for (int p = 0; p < PLAYERS; p++) {
                    out.set(to + 2 * p, px[p]);
                    out.set(to + 2 * p + 1, py[p]);
                }
                out.set(to + 2 * PLAYERS, bx);
                out.set(to + 2 * PLAYERS + 1, by);
            }
        }
        if (filming == 0) {
            out.set(at, goals);
            out.set(at + 1, shots);
            out.set(at + 2, won);
            out.set(at + 3, box);
        }
        return end < 0 ? NOTHING : end;
    }
}
