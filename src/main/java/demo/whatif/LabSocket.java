package demo.whatif;

import demo.whatif.Lab.Move;
import io.quarkus.websockets.next.OnTextMessage;
import io.quarkus.websockets.next.WebSocket;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import tools.jackson.databind.ObjectMapper;

/** The page asks, one question after the other, and gets one answer for each. */
@Singleton
@WebSocket(path = "/lab")
public class LabSocket {

    /** @param goal which @param what MATCH, CHANCES, PLACES, FIX or FILM @param who for PLACES @param sample for FILM, which future */
    public record Question(int id, int goal, String what, int frame, List<Move> moves, int who, int sample) {
    }

    /** @param doing while it starts */
    public record Answer(int id, String what, String doing, Object is) {
    }

    @Inject
    Show show;
    @Inject
    ObjectMapper json;

    @OnTextMessage
    String asked(String text) throws Exception {
        var q = json.readValue(text, Question.class);
        if (!show.ready()) {
            return json.writeValueAsString(new Answer(q.id, q.what, show.doing(), null));
        }
        var clip = show.clip(q.goal);
        int frame = Math.clamp(q.frame, clip.won, clip.passes.getLast().at() - 1);
        var moves = q.moves == null ? List.<Move>of() : q.moves.stream().filter(m -> m.player() >= 0 && m.player() < Futures.PLAYERS && clip.plays(m.player()))
                .map(m -> new Move(m.player(), Math.clamp(m.x(), -Futures.LENGTH, Futures.LENGTH), Math.clamp(m.y(), -Futures.WIDTH, Futures.WIDTH))).toList();
        Object is = switch (q.what) {
            case "MATCH" -> show.match(q.goal);
            case "CHANCES" -> show.chances(q.goal, frame, moves);
            case "PLACES" -> show.places(q.goal, frame, moves, Math.clamp(q.who, 0, Futures.PLAYERS - 1));
            case "FIX" -> show.fix(q.goal, frame, moves);
            case "FILM" -> show.film(q.goal, frame, moves, q.sample & 0xFFFFF);
            default -> throw new IllegalArgumentException(q.what);
        };
        return json.writeValueAsString(new Answer(q.id, q.what, null, is));
    }
}
