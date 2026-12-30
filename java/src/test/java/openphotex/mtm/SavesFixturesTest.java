package openphotex.mtm;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;
import openphotex.mtm.CpxFile.Cpx;
import openphotex.mtm.CpxFile.CpxWriteCourse;
import openphotex.mtm.CpxFile.CpxWriteInput;
import openphotex.mtm.CpxFile.CpxWriteWall;
import openphotex.mtm.GhostFile.Ghost;
import openphotex.mtm.HighScores.MtmHighScoreTrack;
import openphotex.mtm.PlayerPro.MtmDriver;
import openphotex.mtm.ReplayFile.MtmReplay;
import openphotex.mtm.ReplayFile.MtmReplayPenalty;
import openphotex.mtm.SavedGame.Mtm2SavedGame;
import openphotex.mtm.SeriesFile.Series;
import openphotex.mtm.TrnFile.MtmTrn;
import openphotex.testing.Cases;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

/**
 * The save formats against the group "saves". {@code options.op} says what runs: "parse" reads the input and also writes the
 * result back ({@code written} is the digest of the writer's bytes), "write" runs the writer on {@code options.input}.
 */
class SavesFixturesTest {
    private static void check(String format, Fixtures.Port port) {
        Cases.synthetic("saves", kind -> kind.startsWith(format + "-"), port);
        Fixtures.games(format, Cases.sameMessage(port));
    }

    /** The input, after {@code skipLines} "\n"-ended lines. */
    private static byte[] bytes(Fixture f) {
        int at = 0;
        Integer skip = f.integer("skipLines");
        for (int i = 0; skip != null && i < skip; i++) {
            while (f.bytes()[at] != '\n') at++;
            at++;
        }
        return Arrays.copyOfRange(f.bytes(), at, f.bytes().length);
    }

    private static Map<String, Object> digest(byte[] bytes) {
        return Cases.map("sha256", Fixtures.sha256(bytes), "length", bytes.length);
    }

    private static <T> Object parsed(T value, Function<T, byte[]> write) {
        Object written = null;
        if (value != null) {
            try {
                byte[] bytes = write.apply(value);
                written = bytes == null ? null : digest(bytes);
            } catch (OpenPhotexException e) {
                written = Map.of("error", e.getMessage());
            }
        }
        return Cases.map("parsed", value, "written", written);
    }

    private static <T> Object run(Fixture f, Class<T> type, Function<byte[], T> parse, Function<T, byte[]> write) {
        return switch (f.text("op")) {
            case "parse" -> parsed(parse.apply(bytes(f)), write);
            case "write" -> digest(write.apply(Inputs.of(type, f.option("input"))));
            default -> throw new IllegalStateException(f.text("op"));
        };
    }

    @Test
    void trn() {
        check("trn", f -> run(f, MtmTrn.class, TrnFile::parseTrn, t -> TrnFile.writeTrn(t).getBytes(UTF_8)));
    }

    @Test
    void series() {
        check("series", f -> run(f, Series.class, SeriesFile::parseSeries, s -> SeriesFile.writeSeries(s).getBytes(UTF_8)));
    }

    @Test
    void ghost() {
        check("ghost", f -> run(f, Ghost.class, GhostFile::parseGhost, g -> GhostFile.writeGhost(g).getBytes(UTF_8)));
    }

    private static CpxWriteInput back(Cpx c) {
        return c.rule() == null || c.boxes() == null ? null : new CpxWriteInput(c.rule(), c.boxes(),
                c.walls() == null ? null : c.walls().stream().map(CpxWriteWall::of).toList(), c.points(),
                c.courses() == null ? null : c.courses().stream().map(CpxWriteCourse::of).toList());
    }

    @Test
    void cpx() {
        check("cpx", f -> {
            if (f.text("op").equals("write")) return digest(CpxFile.writeCpx(Inputs.of(CpxWriteInput.class, f.option("input"))));
            Cpx cpx = CpxFile.readCpx(bytes(f));
            // A file Traxx wrote reads and writes back byte for byte.
            if (f.kind().startsWith("cpx-traxx-")) assertArrayEquals(f.bytes(), CpxFile.writeCpx(back(cpx)));
            return parsed(cpx, c -> back(c) == null ? null : CpxFile.writeCpx(back(c)));
        });
    }

    @Test
    void replay() {
        check("replay", f -> {
            if (f.text("op").equals("penalties-at")) {
                Map<String, Double> out = new LinkedHashMap<>();
                ReplayFile.replayPenaltiesAt(Inputs.list(MtmReplayPenalty.class, f.option("penalties")), f.number("time"))
                        .forEach((slot, total) -> out.put(Js.string(slot), total));
                return out;
            }
            return run(f, MtmReplay.class, ReplayFile::parseMtmReplay, r -> ReplayFile.writeMtmReplay(r).getBytes(UTF_8));
        });
    }

    @Test
    void savedGame() {
        check("saved-game", f -> run(f, Mtm2SavedGame.class, SavedGame::parseMtm2SavedGame, SavedGame::writeMtm2SavedGame));
    }

    @Test
    void playerPro() {
        check("player-pro", f -> switch (f.text("op")) {
            case "parse" -> parsed(PlayerPro.parseMtmPlayerPro(bytes(f)), p -> PlayerPro.writeMtmPlayerPro(p).getBytes(UTF_8));
            case "write" -> {
                Map<?, ?> input = (Map<?, ?>) f.option("input");
                double selected = input.get("selected") == null ? 1 : Fixtures.number(input.get("selected"));
                yield digest(PlayerPro.writeMtmPlayerPro(selected, Inputs.list(MtmDriver.class, input.get("drivers"))).getBytes(UTF_8));
            }
            case "new-driver" -> PlayerPro.newMtmDriver(f.text("name"), f.text("truck"), f.text("track"));
            default -> throw new IllegalStateException(f.text("op"));
        });
    }

    @Test
    void highScores() {
        check("high-scores", f -> switch (f.text("op")) {
            case "parse" -> parsed(HighScores.parseMtmHighScores(bytes(f)), HighScores::writeMtmHighScores);
            case "write" -> digest(HighScores.writeMtmHighScores(Inputs.list(MtmHighScoreTrack.class, f.option("input"))));
            case "encipher" -> HighScores.encipherHighScores(f.bytes());
            case "decipher" -> HighScores.decipherHighScores(f.bytes());
            default -> throw new IllegalStateException(f.text("op"));
        });
    }

    @Test
    void penaltiesOfNoList() {
        assertEquals(Map.of(), ReplayFile.replayPenaltiesAt(null, 5));
        assertEquals(Map.of(0.0, 7.0), ReplayFile.replayPenaltiesAt(List.of(new MtmReplayPenalty(1, -0.0, 7)), 1));
    }
}
