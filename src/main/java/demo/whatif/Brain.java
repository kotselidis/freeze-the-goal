package demo.whatif;

import java.io.IOException;
import java.nio.ByteBuffer;
import uk.ac.manchester.tornado.api.math.TornadoMath;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

/** What the players learned from real matches: how they run, and what they do with the ball. Small neural networks, all their numbers in one list. What they see is the same here, on the GPU and in the lessons. */
final class Brain {

    static final int SEES = 56, CELLS = 32; // who runs
    static final int PASS_SEES = 21, PASS_CELLS = 24; // for each teammate
    static final int BALL_SEES = 16, LOST_CELLS = 16;
    static final int SHOT_SEES = 8, SHOT_CELLS = 6; // there are few shots to learn from

    // where the numbers are: of each cell what it takes from each input, and what it adds
    static final int SECOND = CELLS * (SEES + 1), THIRD = SECOND + CELLS * (CELLS + 1), RUNNER = THIRD + 2 * (CELLS + 1); // defenders, then attackers
    static final int USUAL = 2 * RUNNER, SPREAD = USUAL + SEES, CHANCE = SPREAD + SEES; // what they usually see; how different players are, along and across
    static final int PASS = CHANCE + 4, PASS_OUT = PASS + PASS_CELLS * (PASS_SEES + 1);
    static final int LOST = PASS_OUT + PASS_CELLS + 1, LOST_OUT = LOST + LOST_CELLS * (BALL_SEES + 1);
    static final int SHOT = LOST_OUT + LOST_CELLS + 1, SHOT_OUT = SHOT + SHOT_CELLS * (SHOT_SEES + 1);
    static final int FLIGHT = SHOT_OUT + SHOT_CELLS + 1, NUMBERS = FLIGHT + 2; // s a pass takes: at least, and for each m

    private static final int N = Futures.PLAYERS, D = Futures.DEFENDERS;

    private Brain() {
    }

    /** Players who have not seen this match. */
    static void load(String match, FloatArray all) throws IOException {
        try (var in = Brain.class.getResourceAsStream("/data/players/" + match + ".bin")) {
            var numbers = ByteBuffer.wrap(in.readAllBytes()).asFloatBuffer();
            for (int i = 0; i < numbers.capacity(); i++) {
                all.set(i, numbers.get(i));
            }
        }
    }

    /** One cell. */
    static float cell(FloatArray brain, int at, float[] in, int many) {
        float sum = brain.get(at + many);
        for (int k = 0; k < many; k++) {
            sum += brain.get(at + k) * in[k];
        }
        return sum;
    }

    /** Where the last defender but one stands: the offside line. */
    static float line(float[] px) {
        float first = -99f;
        float second = -99f;
        for (int p = 0; p < D; p++) {
            if (px[p] > first) {
                second = first;
                first = px[p];
            } else if (px[p] > second) {
                second = px[p];
            }
        }
        return second;
    }

    /** What a player sees before his next step. @param with who has the ball or will get it @param flying 1 while the ball is on its way @param n,m room for the nearest */
    static void runner(int i, float[] px, float[] py, float[] vx, float[] vy, float bx, float by, float bu, float bv, int with, float flying, float line, float[] n, int[] m, float[] see) {
        float rx = bx - px[i];
        float ry = by - py[i];
        float far = TornadoMath.sqrt(rx * rx + ry * ry);
        float near = TornadoMath.max(far, 1f);
        see[0] = px[i] / 30f;
        see[1] = py[i] / 30f;
        see[2] = vx[i] / 5f;
        see[3] = vy[i] / 5f;
        see[4] = rx / 20f;
        see[5] = ry / 20f;
        see[6] = far / 20f;
        see[7] = rx / near;
        see[8] = ry / near;
        see[9] = bu / 10f;
        see[10] = bv / 10f;
        see[11] = (px[with] - px[i]) / 20f;
        see[12] = (py[with] - py[i]) / 20f;
        see[13] = vx[with] / 5f;
        see[14] = vy[with] / 5f;
        see[15] = flying;
        float gx = 52.5f - px[i];
        see[16] = TornadoMath.sqrt(gx * gx + py[i] * py[i]) / 30f;
        int mine = i < D ? 0 : 1;
        float cx = 0f;
        float cy = 0f;
        float cu = 0f;
        float cv = 0f;
        float ox = 0f;
        float oy = 0f;
        float many = 0f;
        float others = 0f;
        for (int k = 0; k < 7; k++) { // three teammates, four opponents
            n[k] = 1e6f;
            m[k] = i;
        }
        for (int p = 0; p < N; p++) {
            float dx = px[p] - px[i];
            float dy = py[p] - py[i];
            int same = (p < D ? 0 : 1) == mine ? 1 : 0;
            boolean plays = px[p] > -50.9f || py[p] < 32.9f; // who was sent off stands in the corner
            if (plays && p != 0 && p != D) {
                if (same == 1) {
                    cx += px[p];
                    cy += py[p];
                    cu += vx[p];
                    cv += vy[p];
                    many += 1f;
                } else {
                    ox += px[p];
                    oy += py[p];
                    others += 1f;
                }
            }
            if (p != i) {
                float d = dx * dx + dy * dy;
                int from = same == 1 ? 0 : 3;
                int to = same == 1 ? 3 : 7;
                int who = p;
                for (int k = from; k < to; k++) {
                    if (d < n[k]) {
                        float a = n[k];
                        int b = m[k];
                        n[k] = d;
                        m[k] = who;
                        d = a;
                        who = b;
                    }
                }
            }
        }
        for (int k = 0; k < 7; k++) {
            int q = m[k];
            int at = k < 3 ? 17 + 2 * k : 23 + 2 * k;
            int speed = k < 3 ? 6 : 8;
            see[at] = TornadoMath.min(25f, TornadoMath.max(-25f, px[q] - px[i])) / 10f;
            see[at + 1] = TornadoMath.min(25f, TornadoMath.max(-25f, py[q] - py[i])) / 10f;
            see[at + speed] = vx[q] / 5f;
            see[at + speed + 1] = vy[q] / 5f;
        }
        see[45] = (cx / many - px[i]) / 20f;
        see[46] = (cy / many - py[i]) / 20f;
        see[47] = (ox / others - px[i]) / 20f;
        see[48] = (oy / others - py[i]) / 20f;
        see[49] = cu / many / 5f;
        see[50] = cv / many / 5f;
        see[51] = line / 30f;
        see[52] = (line - px[i]) / 15f;
        see[53] = i == with ? 1f : 0f;
        see[54] = i == with ? flying : 0f;
        see[55] = i == 0 || i == D ? 1f : 0f;
    }

    /** What the player on the ball sees. @param age s since he got it @param lanes gets how open the way to each teammate is */
    static void ball(float[] px, float[] py, float[] vx, float[] vy, float bx, float by, int with, float age, float line, float[] lanes, float[] see) {
        float x = px[with];
        float y = py[with];
        int near = 0;
        float first = 1e6f;
        float second = 1e6f;
        float left = TornadoMath.max(0.3f, 52.5f - x);
        float cone = 0f;
        float behind = 0f;
        for (int p = 0; p < D; p++) {
            float dx = px[p] - x;
            float dy = py[p] - y;
            float d = TornadoMath.sqrt(dx * dx + dy * dy);
            if (d < first) {
                second = first;
                first = d;
                near = p;
            } else if (d < second) {
                second = d;
            }
            float s = dx / left;
            if (p > 0 && s > 0f) {
                behind += 1f;
                if (s < 1f && TornadoMath.abs(py[p] - y * (1f - s)) < 3.66f * s + 0.8f) {
                    cone += 1f;
                }
            }
        }
        float open = -9f;
        for (int j = 0; j < D; j++) {
            float tx = px[D + j] - x;
            float ty = py[D + j] - y;
            float far = TornadoMath.sqrt(tx * tx + ty * ty);
            float ux = tx / TornadoMath.max(far, 0.5f);
            float uy = ty / TornadoMath.max(far, 0.5f);
            float lane = 1e6f;
            float side = 1e6f;
            for (int p = 0; p < D; p++) {
                float dx = px[p] - x;
                float dy = py[p] - y;
                float along = dx * ux + dy * uy;
                float to = TornadoMath.min(far, TornadoMath.max(0f, along));
                float across = dx * uy - dy * ux;
                float d = TornadoMath.sqrt(across * across + (along - to) * (along - to));
                lane = TornadoMath.min(lane, d - 0.12f * to);
                side = TornadoMath.min(side, d);
            }
            lanes[2 * j] = lane;
            lanes[2 * j + 1] = side;
            if (D + j != with) {
                open = TornadoMath.max(open, lane);
            }
        }
        float ex = (px[near] - x) / TornadoMath.max(first, 0.3f);
        float ey = (py[near] - y) / TornadoMath.max(first, 0.3f);
        float angle = TornadoMath.atan2(7.32f * left, left * left + y * y - 13.3956f);
        see[0] = x / 30f;
        see[1] = TornadoMath.abs(y) / 20f;
        see[2] = TornadoMath.sqrt(left * left + y * y) / 30f;
        see[3] = angle * 2f;
        see[4] = TornadoMath.min(first, 8f) / 4f;
        see[5] = TornadoMath.min(second, 12f) / 6f;
        see[6] = ((vx[with] - vx[near]) * ex + (vy[with] - vy[near]) * ey) / 5f;
        see[7] = vx[with] / 5f;
        see[8] = TornadoMath.sqrt(vx[with] * vx[with] + vy[with] * vy[with]) / 5f;
        see[9] = TornadoMath.min(age, 3f) / 1.5f;
        see[10] = age < 0.1f ? 1f : 0f;
        see[11] = cone / 2f;
        see[12] = behind / 5f;
        see[13] = with == D ? 1f : 0f;
        see[14] = open / 3f;
        see[15] = (line - x) / 15f;
    }

    /** What he sees of a teammate. @param j 0 to 10 @param own what he sees anyway */
    static void mate(int j, float[] px, float[] py, float[] vx, float[] vy, int with, float line, float[] lanes, float[] own, float[] see) {
        float ax = px[D + j];
        float ay = py[D + j];
        float tx = ax - px[with];
        float ty = ay - py[with];
        float far = TornadoMath.sqrt(tx * tx + ty * ty);
        float gap = 1e6f;
        for (int p = 0; p < D; p++) {
            float dx = px[p] - ax;
            float dy = py[p] - ay;
            gap = TornadoMath.min(gap, dx * dx + dy * dy);
        }
        see[0] = far / 20f;
        see[1] = TornadoMath.min(far, 6f) / 6f;
        see[2] = tx / 20f;
        see[3] = TornadoMath.abs(ty) / 20f;
        see[4] = TornadoMath.min(8f, TornadoMath.max(-4f, lanes[2 * j])) / 4f;
        see[5] = TornadoMath.min(6f, lanes[2 * j + 1]) / 3f;
        see[6] = TornadoMath.min(10f, TornadoMath.sqrt(gap)) / 5f;
        see[7] = TornadoMath.min(4f, TornadoMath.max(0f, ax - TornadoMath.max(line, px[with]))) / 2f;
        see[8] = TornadoMath.sqrt((52.5f - ax) * (52.5f - ax) + ay * ay) / 30f;
        see[9] = ax / 30f;
        see[10] = TornadoMath.abs(ay) / 20f;
        see[11] = vx[D + j] / 5f;
        see[12] = j == 0 ? 1f : 0f;
        see[13] = (vx[D + j] * tx + vy[D + j] * ty) / TornadoMath.max(far, 0.5f) / 5f;
        see[14] = own[0];
        see[15] = own[1];
        see[16] = own[4];
        see[17] = own[6];
        see[18] = own[7];
        see[19] = own[9];
        see[20] = own[10];
    }

    /** The part of it that matters for a shot. */
    static void shooter(float[] own, float[] see) {
        see[0] = own[2];
        see[1] = own[3];
        see[2] = own[4];
        see[3] = own[9];
        see[4] = own[10];
        see[5] = own[11];
        see[6] = own[12];
        see[7] = own[1];
    }

    /** A small network with one answer. */
    static float ask(FloatArray brain, int at, int out, int sees, int cells, float[] see) {
        float sum = brain.get(out + cells);
        for (int c = 0; c < cells; c++) {
            sum += brain.get(out + c) * TornadoMath.tanh(cell(brain, at + c * (sees + 1), see, sees));
        }
        return sum;
    }
}
