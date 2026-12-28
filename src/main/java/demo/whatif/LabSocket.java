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

    /** @param what MATCH, CHANCES, PLACES, FIX or FILM @param who for PLACES @param sample for FILM, which future */
    public record Question(int id, String what, int frame, List<Move> moves, int who, int sample) {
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
        var match = show.match();
        if (match == null) {
            return json.writeValueAsString(new Answer(q.id, q.what, show.doing(), null));
        }
        int frame = Math.clamp(q.frame, match.won(), match.passes().getLast().at() - 1);
        var moves = q.moves == null ? List.<Move>of() : q.moves.stream().filter(m -> m.player() >= 0 && m.player() < Futures.PLAYERS)
                .map(m -> new Move(m.player(), Math.clamp(m.x(), -Futures.LENGTH, Futures.LENGTH), Math.clamp(m.y(), -Futures.WIDTH, Futures.WIDTH))).toList();
        Object is = switch (q.what) {
            case "MATCH" -> match;
            case "CHANCES" -> show.chances(frame, moves);
            case "PLACES" -> show.places(frame, moves, Math.clamp(q.who, 0, Futures.PLAYERS - 1));
            case "FIX" -> show.fix(frame, moves);
            case "FILM" -> show.film(frame, moves, q.sample & 0xFFFFF);
            default -> throw new IllegalArgumentException(q.what);
        };
        return json.writeValueAsString(new Answer(q.id, q.what, null, is));
    }
}
