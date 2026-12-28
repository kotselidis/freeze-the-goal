package demo.whatif;

import demo.whatif.Lab.Chance;
import demo.whatif.Lab.Move;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/** Holds the moment of the match and the GPU. Only one thread talks to it. */
@Singleton
public class Show {

    private static final Logger LOG = Logger.getLogger("Futures");
    static final int EVERY = 5, FAR = 8; // frames between two points of the curve; m around a player

    @ConfigProperty(name = "quarkus.http.port")
    int port;

    /** A goal, for the page. @param all the matches and days of all goals @param grew how the danger grew, from frame won, every so many frames */
    public record Match(List<String[]> all, Clip.Data data, int frames, int won, int goal, int[] holder, List<Clip.Pass> passes, List<Chance> grew, int every, double grewMs, int futures, String gpu) {
    }

    /** @param was,now chances without and with the changes @param real,changed when a moved player is at the ball of the real attack, from his real place and from the new one */
    public record Chances(Chance was, Chance now, List<Reach.When> real, List<Reach.When> changed, double ms) {
    }

    public record Places(int who, List<Lab.Place> places, double ms) {
    }

    private final ExecutorService one = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("gpu").factory());
    private volatile String trouble;
    private final List<Clip> clips = new ArrayList<>();
    private final List<String[]> names = new ArrayList<>();
    private Match[] matches; // as soon as somebody looks at them
    private volatile boolean ready;
    private Lab lab;

    void start(@Observes StartupEvent event) {
        one.submit(() -> {
            try {
                for (var name : Clip.all()) {
                    var clip = new Clip(name);
                    clips.add(clip);
                    names.add(new String[] {clip.data.match(), clip.data.when()});
                }
                matches = new Match[clips.size()];
                lab = new Lab(clips.getFirst());
                lab.grew(EVERY); // TornadoVM compiles the kernels now
                look(0);
                ready = true;
                LOG.infof("Ready: http://localhost:%d", port);
            } catch (Throwable e) {
                trouble = "The GPU does not work: " + e.getMessage();
                LOG.error(trouble, e);
            }
        });
    }

    private Match look(int goal) throws IOException {
        lab.show(clips.get(goal));
        if (matches[goal] == null) {
            var clip = lab.clip;
            var grew = lab.grew(EVERY);
            matches[goal] = new Match(names, clip.data, clip.frames, clip.won, clip.goal, clip.holder, clip.passes, grew, EVERY, lab.ms, Lab.FUTURES, lab.gpu());
        }
        return matches[goal];
    }

    boolean ready() {
        return ready;
    }

    Clip clip(int goal) {
        return clips.get(Math.clamp(goal, 0, clips.size() - 1));
    }

    Match match(int goal) throws Exception {
        return run(goal, () -> look(Math.clamp(goal, 0, clips.size() - 1)));
    }

    String doing() {
        return trouble == null ? "Starting" : trouble;
    }

    Chances chances(int goal, int frame, List<Move> moves) throws Exception {
        return run(goal, () -> {
            var both = lab.compare(frame, moves);
            var real = moves.stream().map(m -> Reach.when(lab.clip, frame, new Move(m.player(), lab.clip.x(m.player(), frame), lab.clip.y(m.player(), frame)))).toList();
            return new Chances(both.get(0), both.get(1), real, moves.stream().map(m -> Reach.when(lab.clip, frame, m)).toList(), lab.ms);
        });
    }

    Places places(int goal, int frame, List<Move> moves, int who) throws Exception {
        return run(goal, () -> new Places(who, lab.places(frame, moves, who, FAR), lab.ms));
    }

    Lab.Fix fix(int goal, int frame, List<Move> moves) throws Exception {
        return run(goal, () -> lab.best(frame, moves));
    }

    Lab.Film film(int goal, int frame, List<Move> moves, int sample) throws Exception {
        return run(goal, () -> lab.film(frame, moves, sample));
    }

    private <T> T run(int goal, Callable<T> task) throws Exception {
        return one.submit(() -> {
            lab.show(clip(goal));
            return task.call();
        }).get();
    }

    void stop(@Observes ShutdownEvent event) throws InterruptedException {
        one.submit(() -> {
            if (lab != null) {
                lab.close();
            }
        });
        one.shutdown();
        one.awaitTermination(5, TimeUnit.SECONDS);
    }
}
