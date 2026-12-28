package demo.whatif;

import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.math.TornadoMath;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/** What could happen next. Each thread of the GPU plays one future of the attack: everybody runs, the player on the ball passes, runs or shoots, until it is over. */
final class Futures {

    static final int PLAYERS = 22, DEFENDERS = 11; // the first is the goalkeeper
    static final int MOMENT = 4 * PLAYERS + 6; // of each player place and speed; ball: place, speed, who has it, who gets it
    static final int CASE = 6; // which frame, who is tried elsewhere or -1, x, y, whether the visitor's changes count
    static final int GOAL = 0, SHOT = 1, LOST = 2, NOTHING = 3, ENDS = 4;

    static final float STEP = 0.1f, LENGTH = 52.5f, WIDTH = 34f, POST = 3.66f; // s, m
    static final int STEPS = 90; // 9 s
    static final float FAST = 7.8f, PUSH = 6f, KEEPER = 5f; // m/s, m/s2, m/s
    private static final float REACTS = 0.3f; // s until a defender does something new
    private static final float REACH = 0.9f, CONTROL = 1.1f; // m

    /** How the players decide: numbers in a list, in this order. */
    static final int KEEP = 0; // what it is worth just to keep the ball
    static final int EAGER = 1; // to shoot
    static final int TAKES = 2; // how often a defender who is close takes the ball in a tenth of a second
    static final int WRONG = 3; // rad, how far a pass goes wrong at most
    static final int FIGHT = 4; // how often the attacker loses a ball that comes to him while a defender is next to him
    static final int THINK = 5; // how much longer than half a second it takes to decide
    static final int LANE = 6; // how much a defender next to its way spoils a pass, seen from the passer
    static final int HABITS = 7;

    private Futures() {
    }

    static void clear(KernelContext gpu, IntArray counts, int many) {
        int id = gpu.globalIdx;
        if (id < many) {
            counts.set(id, 0);
        }
    }

    /** @param moved place of each player where the visitor put him, after 1 if he did @param cases what to try @param habits how the players decide @param size how many cases, how many futures @param counts how the futures of each case end */
    static void play(KernelContext gpu, FloatArray moments, FloatArray moved, FloatArray cases, FloatArray habits, IntArray size, IntArray counts) {
        int id = gpu.globalIdx;
        if (id < size.get(1)) {
            int kase = id % size.get(0);
            int end = future(moments, moved, cases, habits, kase, id / size.get(0), moments, 0);
            gpu.atomicAdd(counts, kase * ENDS + end, 1);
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

    /** How likely a shot from here is a goal: from the 130 shots with a foot in seven matches, and from how well the goalkeeper stands. @param before defenders in the way @param off how far the goalkeeper is from the middle of the shooting angle, in m */
    static float shot(float x, float y, float before, float off) {
        float left = LENGTH - x;
        float far = TornadoMath.sqrt(left * left + y * y);
        float angle = TornadoMath.atan2(2f * POST * TornadoMath.max(0.1f, left), left * left + y * y - POST * POST);
        float odds = -2.8531f - 0.0269f * far + 4.2785f * angle - 0.5331f * before + 0.8f * TornadoMath.min(4f, TornadoMath.max(0f, off - 0.6f));
        return 1f / (1f + TornadoMath.exp(-odds));
    }

    /** One future. The same code runs in Java. @param sample the same number is the same luck, in every case @param film gets place of everybody and the ball for each step, if filming is 1 @return how it ends */
    static int future(FloatArray moments, FloatArray moved, FloatArray cases, FloatArray habits, int kase, int sample, FloatArray film, int filming) {
        float[] px = new float[PLAYERS];
        float[] py = new float[PLAYERS];
        float[] vx = new float[PLAYERS];
        float[] vy = new float[PLAYERS];
        int[] mark = new int[PLAYERS];
        float keep = habits.get(KEEP);
        float eager = habits.get(EAGER);
        float takes = habits.get(TAKES);
        float wrong = habits.get(WRONG);
        float fight = habits.get(FIGHT);
        float slow = habits.get(THINK);
        float lane = habits.get(LANE);
        int at = (int) cases.get(kase * CASE) * MOMENT;
        int tried = (int) cases.get(kase * CASE + 1);
        float changes = cases.get(kase * CASE + 4);
        for (int p = 0; p < PLAYERS; p++) {
            float x = moments.get(at + 4 * p);
            float y = moments.get(at + 4 * p + 1);
            if (changes > 0.5f && moved.get(3 * p) > 0.5f) {
                x = moved.get(3 * p + 1);
                y = moved.get(3 * p + 2);
            }
            if (p == tried) {
                x = cases.get(kase * CASE + 2);
                y = cases.get(kase * CASE + 3);
            }
            px[p] = x;
            py[p] = y;
            vx[p] = moments.get(at + 4 * p + 2);
            vy[p] = moments.get(at + 4 * p + 3);
            mark[p] = DEFENDERS;
        }
        int b = at + 4 * PLAYERS;
        float bx = moments.get(b);
        float by = moments.get(b + 1);
        float bvx = moments.get(b + 2);
        float bvy = moments.get(b + 3);
        int holder = (int) moments.get(b + 4);
        int target = (int) moments.get(b + 5);
        if (holder >= 0) {
            bx = px[holder];
            by = py[holder];
            target = holder;
        }
        float think = slow * (0.15f + 0.7f * dice(sample, 1)); // s until the player on the ball decides
        float held = 0f;
        int end = -1;
        int passer = -1;
        for (int step = 0; step < STEPS; step++) {
            if (end < 0) {
                float time = step * STEP;
                int luck = 100 + step * 40;
                // the line of offside: the second last defender, or the ball
                float last = -LENGTH;
                float second = -LENGTH;
                for (int p = 0; p < DEFENDERS; p++) {
                    float x = px[p];
                    if (x > last) {
                        second = last;
                        last = x;
                    } else if (x > second) {
                        second = x;
                    }
                }
                float line = TornadoMath.max(second, bx);

                if (holder >= 0) {
                    held += STEP;
                    think -= STEP;
                    // is somebody close enough to take the ball?
                    float close = 99f;
                    for (int p = 0; p < DEFENDERS; p++) {
                        float dx = px[p] - bx;
                        float dy = py[p] - by;
                        close = TornadoMath.min(close, TornadoMath.sqrt(dx * dx + dy * dy));
                    }
                    if (close < 1.3f && held > 0.3f && dice(sample, luck) < takes) {
                        end = LOST;
                    }
                    if (end < 0 && think <= 0f) {
                        float before = 0f;
                        float gx = LENGTH - bx;
                        for (int p = 1; p < DEFENDERS; p++) {
                            float s = (px[p] - bx) / TornadoMath.max(0.5f, gx);
                            float middle = by * (1f - s);
                            if (s > 0f && s < 1f && TornadoMath.abs(py[p] - middle) < POST * s + 0.3f) {
                                before += 1f;
                            }
                        }
                        float far = TornadoMath.sqrt(gx * gx + by * by);
                        float off = TornadoMath.abs(((px[0] - bx) * -by - (py[0] - by) * gx) / TornadoMath.max(1f, far));
                        float chance = shot(bx, by, before, off);
                        // what is best: to shoot, to run on, or to pass? Nobody judges it exactly
                        float best = chance * chance * eager * (0.4f + 1.2f * dice(sample, luck + 1));
                        if (far > 27f) {
                            best = 0f;
                        }
                        int what = -1;
                        float run = (keep + danger(bx + 2f, by)) * TornadoMath.min(1f, 0.2f + close * 0.16f) * (0.4f + 1.2f * dice(sample, luck + 2));
                        if (run > best) {
                            best = run;
                            what = -2;
                        }
                        for (int p = DEFENDERS + 1; p < PLAYERS; p++) {
                            float tx = px[p] + vx[p] * 0.7f;
                            float ty = py[p] + vy[p] * 0.7f;
                            float dx = tx - bx;
                            float dy = ty - by;
                            float length = TornadoMath.sqrt(dx * dx + dy * dy);
                            if (p != holder && length > 4f && length < 45f && (px[p] <= line + 0.2f || px[p] < 0f) && tx < LENGTH && TornadoMath.abs(ty) < WIDTH) {
                                float open = 1f;
                                for (int q = 0; q < DEFENDERS; q++) {
                                    float s = ((px[q] - bx) * dx + (py[q] - by) * dy) / (length * length);
                                    s = TornadoMath.max(0f, TornadoMath.min(1.1f, s));
                                    float ox = px[q] - bx - s * dx;
                                    float oy = py[q] - by - s * dy;
                                    float gap = TornadoMath.sqrt(ox * ox + oy * oy) - 0.8f - s * length * 0.16f;
                                    open = TornadoMath.min(open, TornadoMath.max(0.03f, lane + gap * 0.25f));
                                }
                                float value = (keep + danger(tx, ty)) * open * (0.4f + 1.2f * dice(sample, luck + 3 + p - DEFENDERS));
                                if (value > best) {
                                    best = value;
                                    what = p;
                                }
                            }
                        }
                        if (what == -1) {
                            end = SHOT;
                            if (dice(sample, luck + 20) < chance) {
                                end = GOAL;
                            }
                        } else if (what == -2) {
                            think = slow * (0.4f + 0.5f * dice(sample, luck + 21));
                        } else {
                            float lead = 0.6f;
                            float tx = px[what] + vx[what] * lead;
                            float ty = py[what] + vy[what] * lead;
                            float dx = tx - bx;
                            float dy = ty - by;
                            float length = TornadoMath.sqrt(dx * dx + dy * dy);
                            float speed = TornadoMath.min(24f, 11f + 0.45f * length);
                            float miss = (dice(sample, luck + 22) + dice(sample, luck + 23) - 1f) * wrong;
                            bvx = speed * (dx - dy * miss) / length;
                            bvy = speed * (dy + dx * miss) / length;
                            passer = holder;
                            target = what;
                            holder = -1;
                        }
                    }
                } else {
                    // the ball is on its way: who gets to it?
                    float nx = bx + bvx * STEP;
                    float ny = by + bvy * STEP;
                    float dx = nx - bx;
                    float dy = ny - by;
                    float length = TornadoMath.max(0.0001f, dx * dx + dy * dy);
                    float nearest = 99f;
                    int who = -1;
                    for (int p = 0; p < PLAYERS; p++) {
                        float s = TornadoMath.max(0f, TornadoMath.min(1f, ((px[p] - bx) * dx + (py[p] - by) * dy) / length));
                        float ox = px[p] - bx - s * dx;
                        float oy = py[p] - by - s * dy;
                        float gap = TornadoMath.sqrt(ox * ox + oy * oy);
                        float reach = CONTROL;
                        if (p < DEFENDERS) {
                            reach = REACH;
                        }
                        if (p == 0) {
                            reach = 1.6f;
                        }
                        if (p != passer && gap < reach && gap < nearest) {
                            nearest = gap;
                            who = p;
                        }
                    }
                    bx = nx;
                    by = ny;
                    bvx *= 0.985f;
                    bvy *= 0.985f;
                    if (who >= DEFENDERS) {
                        holder = who;
                        target = who;
                        held = 0f;
                        think = slow * (0.2f + 0.8f * dice(sample, luck + 24));
                        float close = 99f;
                        for (int p = 1; p < DEFENDERS; p++) {
                            float ox = px[p] - bx;
                            float oy = py[p] - by;
                            close = TornadoMath.min(close, TornadoMath.sqrt(ox * ox + oy * oy));
                        }
                        if (close < 1.8f && dice(sample, luck + 26) < fight) {
                            end = LOST;
                        }
                    } else if (who >= 0) {
                        float hard = TornadoMath.sqrt(bvx * bvx + bvy * bvy);
                        if (dice(sample, luck + 25) < TornadoMath.max(0.35f, 1.05f - hard * 0.03f)) {
                            end = LOST;
                        }
                    }
                    if (TornadoMath.abs(bx) > LENGTH || TornadoMath.abs(by) > WIDTH) {
                        end = LOST;
                    }
                }

                if (step % 5 == 0) { // the defenders look around: who is closest to me, and dangerous?
                    for (int p = 1; p < DEFENDERS; p++) {
                        float best = 1e9f;
                        for (int q = DEFENDERS + 1; q < PLAYERS; q++) {
                            float dx = px[q] + 1.5f - px[p];
                            float dy = py[q] - py[p];
                            float cost = TornadoMath.sqrt(dx * dx + dy * dy) - 30f * danger(px[q], py[q]);
                            for (int o = 1; o < p; o++) {
                                if (mark[o] == q) {
                                    cost += 5f;
                                }
                            }
                            if (cost < best) {
                                best = cost;
                                mark[p] = q;
                            }
                        }
                    }
                }
                // the two who go to the ball
                int first = -1;
                int also = -1;
                float one = 1e9f;
                float two = 1e9f;
                float ahead = 0f;
                if (holder < 0) {
                    ahead = 0.5f;
                }
                float ballX = bx + bvx * ahead;
                float ballY = by + bvy * ahead;
                if (holder >= 0) {
                    ballX = bx + 0.9f;
                    ballY = by * (1f - 0.9f / TornadoMath.max(1f, LENGTH - bx));
                }
                for (int p = 1; p < DEFENDERS; p++) {
                    float dx = px[p] - ballX;
                    float dy = py[p] - ballY;
                    float gap = TornadoMath.sqrt(dx * dx + dy * dy);
                    if (px[p] < bx) {
                        gap += 2f; // he has to run after it
                    }
                    if (gap < one) {
                        two = one;
                        also = first;
                        one = gap;
                        first = p;
                    } else if (gap < two) {
                        two = gap;
                        also = p;
                    }
                }
                for (int p = 0; p < PLAYERS; p++) {
                    float tx = px[p] + vx[p];
                    float ty = py[p] + vy[p];
                    float most = FAST;
                    if (p == 0) { // the goalkeeper stands between the ball and the goal
                        float gx = LENGTH - bx;
                        float far = TornadoMath.max(1f, TornadoMath.sqrt(gx * gx + by * by));
                        float out = TornadoMath.min(5f, 0.2f * far);
                        tx = LENGTH - out * gx / far;
                        ty = by * out / far;
                        most = KEEPER;
                    } else if (p < DEFENDERS) {
                        if (time >= REACTS) {
                            if (p == first) {
                                tx = ballX;
                                ty = ballY;
                            } else {
                                float goal = TornadoMath.max(1f, LENGTH - px[mark[p]]);
                                float tight = 1.5f;
                                if (p == also) {
                                    tight = 1f;
                                }
                                tx = px[mark[p]] + vx[mark[p]] * 0.4f + tight;
                                ty = (py[mark[p]] + vy[mark[p]] * 0.4f) * (1f - tight / goal);
                                // and a little towards the way from the ball to the goal
                                float way = (LENGTH + bx) * 0.5f;
                                tx = 0.8f * tx + 0.2f * way;
                                ty = 0.8f * ty + 0.2f * by * 0.5f;
                            }
                        }
                    } else if (p == holder) {
                        float side = (dice(sample, 60 + p) - 0.5f) * 10f;
                        tx = px[p] + 5f;
                        ty = py[p] + (side - py[p]) * 0.12f;
                        most = 6f;
                    } else if (holder < 0 && p == target) {
                        float dx = px[p] - bx;
                        float dy = py[p] - by;
                        float speed = bvx * bvx + bvy * bvy + 0.01f;
                        float s = TornadoMath.max(0.1f, (dx * bvx + dy * bvy) / speed);
                        tx = bx + bvx * s;
                        ty = by + bvy * s;
                    } else if (p > DEFENDERS) { // go on, and more and more to a place of his own near the goal
                        float ownX = 30f + 17f * dice(sample, 10 + p);
                        float ownY = py[p] * 0.5f + (dice(sample, 40 + p) - 0.5f) * 20f;
                        float share = TornadoMath.min(0.8f, 0.2f + time * 0.15f);
                        tx = (1f - share) * (px[p] + vx[p] * 1.2f) + share * TornadoMath.max(px[p], ownX);
                        ty = (1f - share) * (py[p] + vy[p] * 1.2f) + share * ownY;
                        tx = TornadoMath.min(tx, line - 0.3f);
                        most = 7f;
                    }
                    float wx = (tx - px[p]) * 2f;
                    float wy = (ty - py[p]) * 2f;
                    float w = TornadoMath.sqrt(wx * wx + wy * wy);
                    if (w > most) {
                        wx *= most / w;
                        wy *= most / w;
                    }
                    float ax = wx - vx[p];
                    float ay = wy - vy[p];
                    float a = TornadoMath.sqrt(ax * ax + ay * ay);
                    if (a > PUSH * STEP) {
                        ax *= PUSH * STEP / a;
                        ay *= PUSH * STEP / a;
                    }
                    vx[p] += ax;
                    vy[p] += ay;
                    px[p] += vx[p] * STEP;
                    py[p] += vy[p] * STEP;
                }
                if (holder >= 0) {
                    bx = px[holder];
                    by = py[holder];
                    bvx = vx[holder];
                    bvy = vy[holder];
                }
            }
            if (filming == 1) {
                int to = step * (2 * PLAYERS + 2);
                for (int p = 0; p < PLAYERS; p++) {
                    film.set(to + 2 * p, px[p]);
                    film.set(to + 2 * p + 1, py[p]);
                }
                film.set(to + 2 * PLAYERS, bx);
                film.set(to + 2 * PLAYERS + 1, by);
            }
        }
        if (end < 0) {
            end = NOTHING;
        }
        return end;
    }

    /** How good a place is for the attack, 0 to 1: near the goal, and in the middle. */
    static float danger(float x, float y) {
        float left = TornadoMath.max(0f, LENGTH - x);
        float far = TornadoMath.sqrt(left * left + 1.6f * y * y);
        return 0.25f * TornadoMath.exp(-far / 11f) + 0.02f * TornadoMath.exp(-far / 40f);
    }
}
