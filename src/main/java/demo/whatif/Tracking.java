package demo.whatif;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

/** A whole match, for the lessons: the files of the match, its events and the places of everybody, 25 times a second. */
final class Tracking {

    static final int EVERY = 5; // frames, a fifth of a second
    static final int KEEPS = 0, LOSES = 12, SHOOTS = 13, UNKNOWN = -1; // 1 to 11: passes to this attacker
    private static final int START = 10_000, HALF = 100_000, SIZE = 180_000, N = Futures.PLAYERS, D = Futures.DEFENDERS;

    /** A fifth of a second. @param moment as the kernel reads it @param next speed of everybody after it, or null @param does what the player on the ball does, or UNKNOWN @param known whether it is known who has the ball or gets it */
    record Step(int frame, float[] moment, float[] next, int does, boolean known) {
    }

    /** A moment to test: what happened within nine seconds? @param shot a shot, and the ball was never lost before @param won the defenders win the ball within SOON, or it goes out @param box before that the attackers have it in the box, or shoot @param known whether the last two are known */
    record Test(int frame, float[] moment, boolean shot, boolean won, boolean box, boolean known) {
    }

    private record Shot(int frame, int team, int player) {
    }

    final String name;
    final List<Step> steps = new ArrayList<>();
    final List<Test> tests = new ArrayList<>();
    final List<Clip.Data> goals = new ArrayList<>(); // from open play
    int spells, shots;

    private final Map<String, Integer> players = new HashMap<>();
    private final List<String> teams = new ArrayList<>();
    private final Map<Integer, Clip.Player> shirts = new HashMap<>();
    private String home, away, day;
    private int[] team;
    private boolean[] keeper;
    private float[][] x, y;
    private final float[] bx = empty(), by = empty(), bz = empty();
    private final byte[] owner = new byte[SIZE], live = new byte[SIZE]; // 1, 2
    private final int[] of = new int[3]; // which team that is
    private final int[][] side = new int[2][2];

    /** @param folder with match.xml, events.xml and positions.xml */
    Tracking(Path folder) throws Exception {
        name = folder.getFileName().toString();
        lineup(folder.resolve("match.xml"));
        positions(folder.resolve("positions.xml"));
        sides();
        var goals = shots(folder.resolve("events.xml"));
        cut(folder.resolve("events.xml"));
        var spells = spells(goals);
        steps(spells);
        tests(goals, spells);
        x = y = null;
    }

    private static float[] empty() {
        var all = new float[SIZE];
        Arrays.fill(all, Float.NaN);
        return all;
    }

    private static List<Element> all(Path file, String tag) throws Exception {
        var nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file.toFile()).getElementsByTagName(tag);
        var all = new ArrayList<Element>();
        for (int i = 0; i < nodes.getLength(); i++) {
            all.add((Element) nodes.item(i));
        }
        return all;
    }

    private void lineup(Path file) throws Exception {
        var general = all(file, "General").getFirst();
        home = general.getAttribute("HomeTeamName");
        away = general.getAttribute("GuestTeamName");
        day = LocalDate.parse(general.getAttribute("KickoffTime").substring(0, 10)).format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH));
        var sides = new ArrayList<Integer>();
        var keepers = new ArrayList<Boolean>();
        for (var t : all(file, "Team")) {
            teams.add(t.getAttribute("TeamId"));
            var list = t.getElementsByTagName("Player");
            for (int i = 0; i < list.getLength(); i++) {
                var p = (Element) list.item(i);
                players.put(p.getAttribute("PersonId"), sides.size());
                shirts.put(sides.size(), new Clip.Player(Integer.parseInt(p.getAttribute("ShirtNumber")), p.getAttribute("PlayingPosition")));
                sides.add(teams.size() - 1);
                keepers.add(p.getAttribute("PlayingPosition").equals("TW"));
            }
        }
        team = sides.stream().mapToInt(i -> i).toArray();
        keeper = new boolean[team.length];
        for (int i = 0; i < team.length; i++) {
            keeper[i] = keepers.get(i);
        }
        x = new float[team.length][];
        y = new float[team.length][];
    }

    private static String get(String line, String key) {
        int at = line.indexOf(" " + key + "=\"");
        return at < 0 ? null : line.substring(at + key.length() + 3, line.indexOf('"', at + key.length() + 3));
    }

    private void positions(Path file) throws IOException {
        try (var in = Files.newBufferedReader(file, StandardCharsets.ISO_8859_1)) {
            int who = -2; // -1 for the ball, -2 for a referee
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                if (line.contains("<FrameSet")) {
                    who = "BALL".equals(get(line, "TeamId")) ? -1 : players.getOrDefault(get(line, "PersonId"), -2);
                    if (who >= 0 && x[who] == null) {
                        x[who] = empty();
                        y[who] = empty();
                    }
                } else if (who > -2 && line.contains("<Frame ")) {
                    int n = Integer.parseInt(get(line, "N"));
                    float px = Float.parseFloat(get(line, "X")), py = Float.parseFloat(get(line, "Y"));
                    if (who >= 0) {
                        x[who][n] = px;
                        y[who][n] = py;
                    } else {
                        bx[n] = px;
                        by[n] = py;
                        bz[n] = Float.parseFloat(get(line, "Z"));
                        owner[n] = Byte.parseByte(get(line, "BallPossession"));
                        live[n] = Byte.parseByte(get(line, "BallStatus"));
                    }
                }
            }
        }
    }

    private boolean plays(int p, int n) {
        return x[p] != null && !Float.isNaN(x[p][n]);
    }

    private void sides() {
        for (int h = 0; h < 2; h++) {
            for (int t = 0; t < 2; t++) {
                double sum = 0;
                for (int p = 0; p < team.length; p++) {
                    for (int n = h == 0 ? START : HALF; n < (h == 0 ? HALF : SIZE); n += 25) {
                        sum += team[p] == t && keeper[p] && plays(p, n) ? x[p][n] : 0;
                    }
                }
                side[t][h] = sum > 0 ? -1 : 1; // away from the own goalkeeper
            }
        }
        int[][] votes = new int[3][2];
        for (int n = START; n < SIZE; n += 25) {
            int near = nearest(n);
            if (near >= 0 && live[n] == 1 && gap(near, n) < 0.7) {
                votes[owner[n]][team[near]]++;
            }
        }
        of[1] = votes[1][0] > votes[1][1] ? 0 : 1;
        of[2] = votes[2][0] > votes[2][1] ? 0 : 1;
    }

    private double gap(int p, int n) {
        return Math.hypot(x[p][n] - bx[n], y[p][n] - by[n]);
    }

    private int nearest(int n) {
        int near = -1;
        for (int p = 0; p < team.length && !Float.isNaN(bx[n]); p++) {
            near = plays(p, n) && (near < 0 || gap(p, n) < gap(near, n)) ? p : near;
        }
        return near;
    }

    private int owns(int n) {
        return owner[n] == 0 ? -1 : of[owner[n]];
    }

    private List<Shot> shots(Path file) throws Exception {
        var all = new ArrayList<Shot>();
        for (var s : all(file, "ShotAtGoal")) {
            var event = (Element) s.getParentNode();
            boolean straight = List.of("penaltyKick", "freeKick").contains(s.getAttribute("BuildUp")) && s.getAttribute("AssistAction").isEmpty();
            if (event.getTagName().equals("Event") && !s.getAttribute("TakerSetup").equals("penalty") && !straight && event.hasAttribute("CalculatedFrame")) {
                all.add(new Shot(Integer.parseInt(event.getAttribute("CalculatedFrame")), teams.indexOf(s.getAttribute("Team")), players.get(s.getAttribute("Player"))));
            }
        }
        return all;
    }

    /** Cuts out the goals from open play, each from when the team wins the ball. */
    private void cut(Path file) throws Exception {
        for (var in : all(file, "Substitution")) {
            var who = players.get(in.getAttribute("PlayerIn"));
            if (who != null && shirts.get(who).place().isEmpty()) {
                shirts.put(who, new Clip.Player(shirts.get(who).number(), in.getAttribute("PlayingPosition")));
            }
        }
        for (var hit : all(file, "SuccessfulShot")) {
            var shot = (Element) hit.getParentNode();
            var event = (Element) shot.getParentNode();
            if (!event.getTagName().equals("Event") || List.of("penaltyKick", "freeKick", "cornerKick").contains(shot.getAttribute("BuildUp"))) {
                continue;
            }
            int at = Integer.parseInt(event.getAttribute("CalculatedFrame")), attack = teams.indexOf(shot.getAttribute("Team")), turn = side[attack][at < HALF ? 0 : 1];
            int from = at;
            for (int others = 0; at - from < 14 * 25 && live[from - 1] == 1 && others < 13;) {
                from--;
                others = owns(from) == attack ? 0 : others + 1;
                from += others == 13 ? 13 : 0; // half a second: the others really had it
            }
            if (at - from < 50) {
                continue; // a gift, nothing to change
            }
            from -= 25;
            int until = at;
            while (until < at + 75 && bx[until] * turn < Futures.LENGTH - 0.1 && !(bx[until] * turn > Futures.LENGTH - 2 && Math.abs(by[until]) < 4 && bx[until] == bx[until + 1] && by[until] == by[until + 1])) { // or it is no longer followed
                until++;
            }
            until += 24;
            int[] who = new int[N], many = {1, 1};
            Arrays.fill(who, -1);
            for (int p = 0; p < team.length; p++) {
                if (plays(p, from) && plays(p, until)) {
                    int s = team[p] == attack ? 1 : 0;
                    who[s * D + (keeper[p] ? 0 : many[s]++)] = p;
                }
            }
            int length = until - from + 1;
            int[][] px = new int[N][length], py = new int[N][length], ball = new int[3][length];
            var lineup = new ArrayList<Clip.Player>();
            for (int k = 0; k < N; k++) {
                lineup.add(who[k] < 0 ? new Clip.Player(0, "") : shirts.get(who[k])); // 0: sent off
                for (int i = 0; i < length; i++) {
                    px[k][i] = who[k] < 0 ? -5100 : Math.round(x[who[k]][from + i] * turn * 100);
                    py[k][i] = who[k] < 0 ? 3300 : Math.round(y[who[k]][from + i] * turn * 100);
                }
            }
            for (int i = 0; i < length; i++) {
                ball[0][i] = Math.round(bx[from + i] * turn * 100);
                ball[1][i] = Math.round(by[from + i] * turn * 100);
                ball[2][i] = Math.round(bz[from + i] * 100);
            }
            int minute = at < HALF ? Math.min(45, (at - START) / 1500 + 1) : Math.min(90, 46 + (at - HALF) / 1500);
            goals.add(new Clip.Data(home + " " + hit.getAttribute("CurrentResult").replace(':', '\u2013') + " " + away, day + ", minute " + minute, name, lineup, px, py, ball));
        }
    }

    /** Who had the ball from when to when, and what then: {who, from, until, next player or -1 lost or -2 shot, when he gets it}. */
    private List<int[]> spells(List<Shot> goals) {
        var all = new ArrayList<int[]>();
        int n = START;
        int[] near = new int[SIZE];
        for (int i = START; i < SIZE; i++) {
            int p = live[i] == 1 && bz[i] < 2.2 ? nearest(i) : -1;
            near[i] = p >= 0 && gap(p, i) < 1.1 ? p : -1;
        }
        while (n < SIZE - 4) {
            if (near[n] < 0) {
                n++;
                continue;
            }
            int e = n;
            while (e + 1 < SIZE - 4 && near[e + 1] == near[n]) {
                e++;
            }
            int a = n - 3, b = e + 3;
            double jump = Math.hypot(speed(bx, b, 1) - speed(bx, a, 1), speed(by, b, 1) - speed(by, a, 1));
            int who = near[n];
            if ((e - n >= 5 || jump > 4) && (owns((n + e) / 2) == team[who] || owns(e) == team[who])) {
                var last = all.isEmpty() ? null : all.getLast();
                if (last != null && last[0] == who && calm(last[2], n, team[who], 1)) {
                    last[2] = e;
                } else {
                    all.add(new int[] {who, n, e, -1, e});
                }
            }
            n = e + 1;
        }
        for (int k = 0; k + 1 < all.size(); k++) {
            int[] s = all.get(k), next = all.get(k + 1);
            if (team[s[0]] == team[next[0]] && next[1] - s[2] < 150 && calm(s[2], next[1], team[s[0]], 0.9)) {
                s[3] = next[0];
                s[4] = next[1];
            }
        }
        for (var shot : goals) {
            int k = -1;
            for (int i = 0; i < all.size() && k < 0; i++) {
                var s = all.get(i);
                k = s[0] == shot.player && s[3] != -2 && s[1] - 12 <= shot.frame && shot.frame <= s[2] + 30 ? i : k;
            }
            if (k >= 0) {
                all.get(k)[3] = -2;
                shots++;
            } else { // a touch too short to be seen, like a header
                int i = 0;
                while (i < all.size() && all.get(i)[1] <= shot.frame) {
                    i++;
                }
                var before = i == 0 ? null : all.get(i - 1);
                if (before != null && team[before[0]] == shot.team && before[0] != shot.player && shot.frame - before[2] > 2 && shot.frame - before[2] < 150) {
                    before[3] = shot.player;
                    before[4] = shot.frame - 2;
                    all.add(i, new int[] {shot.player, shot.frame - 2, shot.frame + 2, -2, shot.frame + 2});
                    shots++;
                }
            }
        }
        spells = all.size();
        return all;
    }

    /** Whether the ball stays in play, and with a team. */
    private boolean calm(int from, int to, int t, double part) {
        int with = 0;
        for (int n = from; n < to; n++) {
            if (live[n] != 1) {
                return false;
            }
            with += owns(n) == t ? 1 : 0;
        }
        return with >= part * (to - from);
    }

    private static float speed(float[] of, int n, int by) {
        return (of[n + by] - of[n - by]) * 25f / (2 * by);
    }

    /** Everybody, defenders first, with the attack to the right. @param slots gets who is who @return null if somebody is missing */
    private float[] moment(int n, int[] slots) {
        int attack = owns(n);
        if (attack < 0 || live[n] != 1 || Float.isNaN(speed(bx, n, 2)) || Float.isNaN(speed(by, n, 2))) {
            return null;
        }
        int turn = side[attack][n < HALF ? 0 : 1];
        var m = new float[Futures.MOMENT];
        int[] many = {1, 1}, keepers = {0, 0};
        Arrays.fill(slots, -1);
        for (int k = 0; k < N; k++) {
            m[4 * k] = -51; // who was sent off
            m[4 * k + 1] = 33;
        }
        for (int p = 0; p < team.length; p++) {
            if (x[p] == null || Float.isNaN(speed(x[p], n, 2)) || !plays(p, n)) {
                continue;
            }
            int s = team[p] == attack ? 1 : 0;
            int slot = s * D + (keeper[p] ? 0 : many[s]);
            if (keeper[p] ? ++keepers[s] > 1 : ++many[s] > D) {
                return null;
            }
            slots[slot] = p;
            m[4 * slot] = x[p][n] * turn;
            m[4 * slot + 1] = y[p][n] * turn;
            m[4 * slot + 2] = speed(x[p], n, 2) * turn;
            m[4 * slot + 3] = speed(y[p], n, 2) * turn;
        }
        if (keepers[0] != 1 || keepers[1] != 1 || many[0] < 9 || many[1] < 9) {
            return null;
        }
        m[4 * N] = bx[n] * turn;
        m[4 * N + 1] = by[n] * turn;
        m[4 * N + 2] = speed(bx, n, 2) * turn;
        m[4 * N + 3] = speed(by, n, 2) * turn;
        return m;
    }

    private static int slot(int[] slots, int who) {
        for (int k = D; k < N; k++) {
            if (slots[k] == who) {
                return k;
            }
        }
        return -1;
    }

    private float[] ages; // s, for how long the player on the ball has it

    private void steps(List<int[]> spells) {
        int many = (SIZE - 10 - START) / EVERY;
        int[] with = new int[many], does = new int[many];
        boolean[] flies = new boolean[many];
        ages = new float[many];
        Arrays.fill(with, -1);
        Arrays.fill(does, UNKNOWN);
        for (int[] s : spells) {
            int from = (s[1] - START + EVERY - 1) / EVERY, to = Math.min(many - 1, (s[2] - START) / EVERY);
            from = Math.min(from, to);
            for (int i = from; i <= to; i++) {
                with[i] = s[0];
                flies[i] = false;
                ages[i] = (i - from) * Futures.STEP;
                does[i] = i < to ? KEEPS : s[3] == -1 ? LOSES : s[3] == -2 ? SHOOTS : 100 + s[3];
            }
            if (s[3] >= 0) {
                for (int i = to + 1; i < Math.min(many, (s[4] - START + EVERY - 1) / EVERY); i++) {
                    with[i] = s[3];
                    flies[i] = true;
                }
            }
        }
        int[] slots = new int[N], after = new int[N];
        float[] next = moment(START + 2 * EVERY, after);
        for (int i = 2; i + 1 < many; i++) {
            float[] now = next;
            System.arraycopy(after, 0, slots, 0, N);
            next = moment(START + (i + 1) * EVERY, after);
            if (now == null) {
                continue;
            }
            int slot = with[i] < 0 ? -1 : slot(slots, with[i]);
            now[4 * N + 4] = Math.max(slot, D);
            now[4 * N + 5] = flies[i] ? 1 : 0;
            now[4 * N + 6] = ages[i];
            float[] then = null;
            if (next != null && Arrays.equals(slots, after) && owns(START + i * EVERY) == owns(START + (i + 1) * EVERY)) {
                then = new float[2 * N];
                for (int p = 0; p < N; p++) {
                    then[2 * p] = next[4 * p + 2];
                    then[2 * p + 1] = next[4 * p + 3];
                }
            }
            int act = does[i];
            if (act >= 100) {
                int to = slot(slots, act - 100);
                act = to < 0 ? UNKNOWN : to - D + 1;
            }
            steps.add(new Step(START + i * EVERY, now, then, flies[i] ? UNKNOWN : act, slot >= 0));
        }
    }

    /** What happens in the next seconds. */
    private Test soon(List<int[]> spells, int n, float[] m, boolean shot) {
        int k = 0, until = n + Math.round(Futures.SOON * Futures.STEP * 25);
        while (k < spells.size() && spells.get(k)[2] < n) {
            k++;
        }
        if (k == spells.size() || spells.get(k)[1] > n || team[spells.get(k)[0]] != owns(n)) {
            return new Test(n, m, shot, false, false, false);
        }
        int turn = side[owns(n)][n < HALF ? 0 : 1];
        for (;; k++) {
            int[] s = spells.get(k);
            for (int f = Math.max(n, s[1]); f <= Math.min(s[2], until); f++) {
                if (plays(s[0], f) && Futures.box(x[s[0]][f] * turn, y[s[0]][f])) {
                    return new Test(n, m, shot, wins(spells, k, until), true, true);
                }
            }
            if (s[2] > until || s[3] == -2 || s[3] == -1 || s[4] > until || k + 1 == spells.size()) {
                return new Test(n, m, shot, s[3] == -1 && s[2] <= until, s[3] == -2 && s[2] <= until, true);
            }
        }
    }

    private static boolean wins(List<int[]> spells, int k, int until) {
        while (k + 1 < spells.size() && spells.get(k)[3] >= 0 && spells.get(k)[4] <= until) {
            k++;
        }
        return spells.get(k)[3] == -1 && spells.get(k)[2] <= until;
    }

    private void tests(List<Shot> goals, List<int[]> spells) {
        int[] slots = new int[N];
        for (int n = START + 10; n < SIZE - 10; n += 25) {
            float[] m = moment(n, slots);
            if (m == null || m[4 * N] < 0 || bz[n] > 2) {
                continue;
            }
            int with = -1;
            double near = 99, defender = 99;
            for (int k = 0; k < N; k++) {
                double d = Math.hypot(m[4 * k] - m[4 * N], m[4 * k + 1] - m[4 * N + 1]);
                if (k < D) {
                    defender = Math.min(defender, d);
                } else if (d < near) {
                    near = d;
                    with = k;
                }
            }
            if (near > 1.25 || defender < near) {
                continue;
            }
            m[4 * N + 4] = with;
            m[4 * N + 6] = ages[(n - START) / EVERY];
            boolean shot = false;
            for (var s : goals) {
                if (s.team == owns(n) && s.frame - n >= -3 && s.frame - n <= 225) {
                    int same = 0, many = 0;
                    for (int i = n; i <= s.frame; i++) {
                        same += owner[i] == owner[n] ? 1 : 0;
                        many++;
                    }
                    shot = many == 0 || same > 0.93 * many;
                    break;
                }
            }
            tests.add(soon(spells, n, m, shot));
        }
    }
}
