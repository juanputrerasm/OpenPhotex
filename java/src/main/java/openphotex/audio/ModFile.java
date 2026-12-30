package openphotex.audio;

import static openphotex.internal.Bytes.at;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Bytes;
import openphotex.internal.Js;

/**
 * ProTracker modules ({@code .MOD}), the music MTM2 plays through its built-in player (MONSTER.EXE 0x5580f0). Ports
 * {@code src/audio/mod.ts}, which gives the layout: {@link #parseMod} reads the file, {@link #renderMod} plays it into a
 * stereo buffer, once through to where the song loops back on itself.
 */
public final class ModFile {
    private ModFile() {}

    /** The mix level of one channel at full volume, before the square root of the channel count. */
    public static final double MOD_MIX_GAIN = 1.35;

    /**
     * @param length frames, as the header says; {@code data} is shorter in a truncated file
     * @param finetune -8..7
     * @param data signed 8-bit
     */
    public record ModSample(String name, int length, int finetune, int volume, int loopStart, int loopLength, byte[] data) {}

    /** One channel's cell of a row. */
    public record ModCell(int sample, int period, int effect, int param) {}

    /**
     * @param orders all 128 order numbers
     * @param patterns 64 rows * channels cells each
     */
    public record ModSong(
            String title, int channels, int songLength, int[] orders, List<List<ModCell>> patterns, List<ModSample> samples) {}

    /** @param loopStartFrame the frame the song loops back to, when it ran into a row it had already played; else 0 */
    public record RenderedMod(double sampleRate, float[] left, float[] right, int loopStartFrame) {}

    /**
     * @param separation 0 mono .. 1 the Amiga's hard left and right
     * @param maxSeconds where to stop a song that has not ended or looped
     */
    public record RenderModOptions(double sampleRate, double separation, double maxSeconds) {
        public static final RenderModOptions DEFAULT = new RenderModOptions(22050, 0.5, 600);
    }

    private static final int HEADER_SIZE = 1084;
    private static final ModCell EMPTY = new ModCell(0, 0, 0, 0);

    /** The channel count a signature means, or 0. */
    public static int modChannels(String signature) {
        switch (signature) {
            case "M.K.", "M!K!", "FLT4", "4CHN":
                return 4;
            case "6CHN":
                return 6;
            case "8CHN", "FLT8", "OCTA", "CD81":
                return 8;
            default:
                return signature.matches("[0-9][0-9]CH") ? Integer.parseInt(signature.substring(0, 2)) : 0;
        }
    }

    /**
     * Read a 31-sample module; null when it is not one.
     *
     * @throws OpenPhotexException ({@code RangeError}) when a sample starts past the end of a truncated file
     */
    public static ModSong parseMod(byte[] bytes) {
        if (bytes.length < HEADER_SIZE) return null;
        int channels = modChannels(Windows1252.decode(bytes, 1080, HEADER_SIZE));
        if (channels == 0) return null;
        int[] orders = new int[128];
        int patternCount = 0;
        for (int i = 0; i < orders.length; i++) {
            orders[i] = bytes[952 + i] & 0xFF;
            patternCount = Math.max(patternCount, orders[i] + 1);
        }
        List<List<ModCell>> patterns = new ArrayList<>(patternCount);
        int at = HEADER_SIZE;
        for (int p = 0; p < patternCount; p++) {
            List<ModCell> cells = new ArrayList<>(64 * channels);
            for (int c = 0; c < 64 * channels; c++, at += 4) {
                int b0 = at(bytes, at, 0);
                int b2 = at(bytes, at + 2, 0);
                cells.add(new ModCell((b0 & 0xF0) | b2 >> 4, (b0 & 0x0F) << 8 | at(bytes, at + 1, 0), b2 & 0x0F, at(bytes, at + 3, 0)));
            }
            patterns.add(cells);
        }
        List<ModSample> samples = new ArrayList<>(31);
        for (int i = 0; i < 31; i++) {
            int o = 20 + i * 30;
            int finetune = bytes[o + 24] & 15;
            int length = word(bytes, o + 22) * 2;
            if (at > bytes.length) throw OpenPhotexException.range("Invalid typed array length: 0");
            samples.add(new ModSample(text(bytes, o, 22), length, finetune > 7 ? finetune - 16 : finetune, Math.min(64, bytes[o + 25] & 0xFF),
                    word(bytes, o + 26) * 2, word(bytes, o + 28) * 2, Bytes.slice(bytes, at, at + length)));
            at += length;
        }
        return new ModSong(text(bytes, 0, 20), channels, Math.min(128, Math.max(1, bytes[950] & 0xFF)), orders, patterns, samples);
    }

    /** Big-endian. */
    private static int word(byte[] b, int at) {
        return (b[at] & 0xFF) << 8 | (b[at + 1] & 0xFF);
    }

    private static String text(byte[] b, int at, int width) {
        return Js.trim(Windows1252.decode(b, at, Bytes.nul(b, at, at + width)));
    }

    /** {@link #renderMod(ModSong, RenderModOptions)} with {@link RenderModOptions#DEFAULT}. */
    public static RenderedMod renderMod(ModSong song) {
        return renderMod(song, RenderModOptions.DEFAULT);
    }

    /**
     * Play a module into a stereo buffer. Stops where the song ends, or runs into a row it has already played (the loop
     * point), or after {@code maxSeconds}.
     */
    public static RenderedMod renderMod(ModSong song, RenderModOptions options) {
        return new Player(song, options).render();
    }

    // ---- the player

    /** Period for each note, finetune 0: C-1 to B-3 (ProTracker's table). */
    private static final int[] PERIODS = {
        856, 808, 762, 720, 678, 640, 604, 570, 538, 508, 480, 453,
        428, 404, 381, 360, 339, 320, 302, 285, 269, 254, 240, 226,
        214, 202, 190, 180, 170, 160, 151, 143, 135, 127, 120, 113,
    };
    /** {@code PERIODS} at finetune -8..7, row {@code finetune + 8}. */
    private static final double[][] TUNED = new double[16][PERIODS.length];
    private static final int[] SINE = new int[32];
    private static final double PAULA = 3546894.6;

    static {
        for (int f = 0; f < 16; f++) {
            for (int i = 0; i < PERIODS.length; i++) TUNED[f][i] = finetuned(i, f - 8);
        }
        for (int i = 0; i < 32; i++) SINE[i] = (int) Js.round(255 * Math.sin(i * Math.PI / 32));
    }

    private static double finetuned(int note, int finetune) {
        return Js.round(PERIODS[note] * Math.pow(2, -finetune / 96.0));
    }

    private static double periodOfNote(int note, int finetune) {
        return finetune >= -8 && finetune <= 7 ? TUNED[finetune + 8][note] : finetuned(note, finetune);
    }

    private static int noteIndexOf(double period, int finetune) {
        int best = 0;
        double bestDiff = Double.POSITIVE_INFINITY;
        for (int i = 0; i < PERIODS.length; i++) {
            double d = Math.abs(periodOfNote(i, finetune) - period);
            if (d < bestDiff) {
                bestDiff = d;
                best = i;
            }
        }
        return best;
    }

    private static double clampPeriod(double p) {
        return Math.max(113, Math.min(856, p));
    }

    private static int clampVolume(int v) {
        return Math.max(0, Math.min(64, v));
    }

    /** Vibrato or tremolo. */
    private static final class Wave {
        int speed;
        int depth;
        int pos;
        int shape;

        void set(int x, int y) {
            if (x != 0) speed = x;
            if (y != 0) depth = y;
        }

        void step() {
            pos = (pos + speed) & 63;
        }

        /** The offset it adds, its amplitude over {@code scale}. */
        int offset(int scale) {
            int p = pos & 31;
            int value = switch (shape & 3) {
                case 1 -> 255 - p * 8; // ramp down
                case 2 -> 255; // square
                default -> SINE[p];
            };
            int offset = value * depth / scale;
            return (pos & 32) != 0 ? -offset : offset;
        }
    }

    private static final class Channel {
        int sample;
        double period;
        double target;
        int volume;
        double pos;
        int portamento;
        final Wave vibrato = new Wave();
        final Wave tremolo = new Wave();
        int offset;
        int loopRow;
        int loopCount;
        ModCell cell = EMPTY;
        boolean active;
        int arpIndex;
        int finetune;
        ModCell pendingNote;

        void retrigger() {
            pos = 0;
            active = true;
        }

        void slideVolume(int x, int y) {
            volume = clampVolume(volume + (x != 0 ? x : -y));
        }
    }

    private static final class Player {
        final ModSong song;
        final double sampleRate;
        final double maxFrames;
        final Channel[] chans;
        final double[] pan;
        final double mixGain;
        float[] left = new float[1 << 20];
        float[] right = new float[1 << 20];
        int n;

        int speed = 6;
        int tempo = 125;
        int order;
        int row;
        int nextOrder;
        int nextRow;
        int patternDelay;

        Player(ModSong song, RenderModOptions options) {
            this.song = song;
            sampleRate = options.sampleRate();
            maxFrames = Math.floor(options.maxSeconds() * sampleRate);
            chans = new Channel[song.channels()];
            pan = new double[chans.length];
            for (int i = 0; i < chans.length; i++) {
                chans[i] = new Channel();
                double side = 0.5 * options.separation();
                pan[i] = (i & 3) == 1 || (i & 3) == 2 ? 0.5 + side : 0.5 - side;
            }
            mixGain = MOD_MIX_GAIN / Math.sqrt(Math.max(1, chans.length));
        }

        ModSample sample(int number) {
            return number > 0 && number <= song.samples().size() ? song.samples().get(number - 1) : null;
        }

        void triggerNote(Channel ch, int sampleNo, int period, boolean tonePortamento) {
            if (sampleNo > 0) {
                ch.sample = sampleNo;
                ModSample s = sample(sampleNo);
                if (s != null) {
                    ch.volume = s.volume();
                    ch.finetune = s.finetune();
                }
            }
            if (period <= 0) return;
            ch.target = periodOfNote(noteIndexOf(period, 0), ch.finetune);
            if (tonePortamento) return;
            ch.period = ch.target;
            ch.retrigger();
            if (ch.vibrato.shape < 4) ch.vibrato.pos = 0;
            if (ch.tremolo.shape < 4) ch.tremolo.pos = 0;
        }

        /** What a cell's effect does on its row's first tick. */
        void firstTick(Channel ch) {
            int param = ch.cell.param();
            int x = param >> 4;
            int y = param & 15;
            switch (ch.cell.effect()) {
                case 0x0 -> {
                    if (param != 0) arpeggio(ch, 0, x, y);
                }
                case 0x3 -> {
                    if (param != 0) ch.portamento = param;
                }
                case 0x4 -> ch.vibrato.set(x, y);
                case 0x7 -> ch.tremolo.set(x, y);
                case 0x9 -> {
                    if (param != 0) ch.offset = param * 256;
                    if (ch.cell.period() > 0) ch.pos = ch.offset;
                }
                case 0xB -> {
                    nextOrder = param;
                    nextRow = 0;
                }
                case 0xC -> ch.volume = Math.min(64, param);
                case 0xD -> {
                    nextRow = x * 10 + y;
                    if (nextOrder < 0) nextOrder = order + 1;
                }
                case 0xE -> extended(ch, x, y);
                case 0xF -> {
                    if (param == 0) { // stop: the end of the song
                        nextOrder = song.songLength();
                        nextRow = 0;
                    } else if (param < 32) {
                        speed = param;
                    } else {
                        tempo = param;
                    }
                }
                default -> {}
            }
        }

        /** E3x, glissando, is not played: slides are always smooth. */
        void extended(Channel ch, int x, int y) {
            switch (x) {
                case 0x4 -> ch.vibrato.shape = y;
                case 0x5 -> ch.finetune = y > 7 ? y - 16 : y;
                case 0x6 -> {
                    if (y == 0) {
                        ch.loopRow = row;
                    } else {
                        boolean back = ch.loopCount == 0;
                        if (back) ch.loopCount = y;
                        else back = --ch.loopCount > 0;
                        if (back) {
                            nextRow = ch.loopRow;
                            if (nextOrder < 0) nextOrder = order;
                        }
                    }
                }
                case 0x7 -> ch.tremolo.shape = y;
                case 0xE -> patternDelay = y;
                default -> fineSlide(ch, x, y);
            }
        }

        /** E1x, E2x, EAx and EBx: once a row, and again each time EEx repeats it. */
        static void fineSlide(Channel ch, int x, int y) {
            switch (x) {
                case 0x1 -> ch.period = clampPeriod(ch.period - y);
                case 0x2 -> ch.period = clampPeriod(ch.period + y);
                case 0xA -> ch.volume = Math.min(64, ch.volume + y);
                case 0xB -> ch.volume = Math.max(0, ch.volume - y);
                default -> {}
            }
        }

        static void arpeggio(Channel ch, int tick, int x, int y) {
            int base = noteIndexOf(ch.target != 0 ? ch.target : ch.period, ch.finetune);
            int step = tick % 3 == 0 ? 0 : tick % 3 == 1 ? x : y;
            ch.arpIndex = Math.min(PERIODS.length - 1, base + step);
        }

        /** Tick 0 here starts a repeat of the row (EEx), which reads no cells and changes no position. */
        void laterTick(Channel ch, int tick) {
            int param = ch.cell.param();
            int x = param >> 4;
            int y = param & 15;
            switch (ch.cell.effect()) {
                case 0x0 -> {
                    if (param != 0) arpeggio(ch, tick, x, y);
                }
                case 0x1 -> ch.period = clampPeriod(ch.period - param);
                case 0x2 -> ch.period = clampPeriod(ch.period + param);
                case 0x3, 0x5 -> {
                    if (ch.target != 0 && ch.period != ch.target) {
                        ch.period = ch.period > ch.target ? Math.max(ch.target, ch.period - ch.portamento)
                                : Math.min(ch.target, ch.period + ch.portamento);
                    }
                    if (ch.cell.effect() == 0x5) ch.slideVolume(x, y);
                }
                case 0x4 -> ch.vibrato.step();
                case 0x6 -> {
                    ch.slideVolume(x, y);
                    ch.vibrato.step();
                }
                case 0x7 -> ch.tremolo.step();
                case 0xA -> ch.slideVolume(x, y);
                case 0xE -> {
                    if (tick == 0) fineSlide(ch, x, y);
                    if (x == 0x9 && y > 0 && tick % y == 0) {
                        ch.retrigger();
                    } else if (x == 0xC && tick == y) {
                        ch.volume = 0;
                    } else if (x == 0xD && tick == y && ch.pendingNote != null) {
                        triggerNote(ch, ch.pendingNote.sample(), ch.pendingNote.period(), false);
                        ch.pendingNote = null;
                    }
                }
                default -> {}
            }
        }

        void startRow() {
            int p = order < song.orders().length ? song.orders()[order] : -1;
            List<ModCell> pattern = p >= 0 && p < song.patterns().size() ? song.patterns().get(p) : List.of();
            for (int c = 0; c < chans.length; c++) {
                int at = row * chans.length + c;
                ModCell cell = at < pattern.size() ? pattern.get(at) : EMPTY;
                chans[c].cell = cell;
                if (cell.effect() == 0xE && cell.param() >> 4 == 0xD && (cell.param() & 15) != 0) {
                    chans[c].pendingNote = cell;
                } else {
                    triggerNote(chans[c], cell.sample(), cell.period(), cell.effect() == 0x3 || cell.effect() == 0x5);
                }
            }
        }

        /** Add {@code frames} of one channel to the mix. Nothing but its position changes between ticks. */
        void mix(double[] l, double[] r, int frames, Channel ch, double pan) {
            ModSample smp = sample(ch.sample);
            if (!ch.active || smp == null || smp.data().length == 0 || ch.period == 0) return;
            int effect = ch.cell.effect();
            double period = effect == 0x0 && ch.cell.param() != 0 ? periodOfNote(ch.arpIndex, ch.finetune) : ch.period;
            if (effect == 0x4 || effect == 0x6) period += ch.vibrato.offset(128);
            int volume = clampVolume(effect == 0x7 ? ch.volume + ch.tremolo.offset(64) : ch.volume);
            double step = PAULA / Math.max(113, period) / sampleRate;
            byte[] data = smp.data();
            int last = data.length - 1;
            boolean looped = smp.loopLength() > 2;
            int end = smp.loopStart() + smp.loopLength();
            for (int f = 0; f < frames && ch.active; f++) {
                long i = (long) Math.floor(ch.pos);
                double value = data[(int) Math.min(i, last)] / 128.0;
                if (i + 1 < data.length || looped) {
                    long next = looped && i + 1 >= end ? smp.loopStart() : i + 1;
                    value += (data[(int) Math.min(next, last)] / 128.0 - value) * (ch.pos - i);
                }
                double level = value * volume / 64 * mixGain;
                l[f] += level * (1 - pan);
                r[f] += level * pan;
                ch.pos += step;
                if (looped) {
                    if (ch.pos >= end) ch.pos = smp.loopStart() + (ch.pos - end) % smp.loopLength();
                } else if (ch.pos >= smp.length()) {
                    ch.active = false;
                }
            }
        }

        void renderTick() {
            int frames = (int) Js.round(sampleRate * 2.5 / tempo);
            if (n + frames > left.length) {
                int size = Math.max(n + frames, left.length * 2);
                left = Arrays.copyOf(left, size);
                right = Arrays.copyOf(right, size);
            }
            double[] l = new double[frames];
            double[] r = new double[frames];
            for (int c = 0; c < chans.length; c++) mix(l, r, frames, chans[c], pan[c]);
            for (int f = 0; f < frames; f++) {
                left[n + f] = (float) Math.max(-1, Math.min(1, l[f]));
                right[n + f] = (float) Math.max(-1, Math.min(1, r[f]));
            }
            n += frames;
        }

        RenderedMod render() {
            // By position and the channels' loop counters: a row an E6x loop repeats is not the song looping.
            Map<List<Integer>, Integer> visited = new HashMap<>();
            int loopStartFrame = 0;
            while (n < maxFrames && order < song.songLength()) {
                List<Integer> key = new ArrayList<>(List.of(order, row));
                for (Channel ch : chans) key.add(ch.loopCount);
                Integer before = visited.putIfAbsent(key, n);
                if (before != null) {
                    loopStartFrame = before;
                    break;
                }
                nextOrder = -1;
                nextRow = -1;
                patternDelay = 0;
                startRow();
                // A row's first tick can change the speed and set a pattern delay (EEx), which repeats the row's ticks.
                for (int tick = 0; tick < speed * (patternDelay + 1) && n < maxFrames; tick++) {
                    for (Channel ch : chans) {
                        if (tick == 0) firstTick(ch);
                        else laterTick(ch, tick % speed);
                    }
                    renderTick();
                }
                nextPosition();
            }
            return new RenderedMod(sampleRate, Arrays.copyOf(left, n), Arrays.copyOf(right, n), loopStartFrame);
        }

        void nextPosition() {
            if (nextOrder >= 0 || nextRow >= 0) {
                order = nextOrder >= 0 ? nextOrder : order + 1;
                row = Math.max(0, nextRow);
            } else {
                row++;
            }
            if (row >= 64) {
                row = 0;
                order++;
            }
        }
    }
}
