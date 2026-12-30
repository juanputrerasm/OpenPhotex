package openphotex.tv;

import java.util.ArrayList;
import java.util.List;
import openphotex.internal.Js;

/**
 * Animated textures (.ANI), also used by MTM2 levels: a count, then per animation its base texture,
 * {@code frameCount,rate} and the frame names, one per line. Ports {@code src/tv/ani.ts}.
 */
public final class TvAni {
    private TvAni() {}

    /** Frames per second at rate 16384: chosen to look like the game, the file does not say. */
    public static final int ANIMATION_BASE_FPS = 8;
    private static final double ANIMATION_BASE_RATE = 16384;

    /**
     * One animated texture.
     *
     * @param baseName the texture slot it replaces
     * @param rate as stored, 16.16
     * @param fps {@code rate} relative to {@link #ANIMATION_BASE_FPS}; ignored when writing
     */
    public record TextureAnimation(String baseName, List<String> frames, double rate, double fps) {}

    /** The animations of a .ANI, those of a single frame left out; empty when it is malformed or null. */
    public static List<TextureAnimation> parseAnimations(byte[] bytes) {
        List<TextureAnimation> animations = new ArrayList<>();
        if (bytes == null) return animations;
        List<String> lines = TvCoords.toDataLines(bytes);
        int i = TvText.firstLine(lines);
        double count = TvText.intAt(lines, i++);
        if (!(count >= 0 && count <= 1024)) return animations;
        for (int n = 0; n < count && i < lines.size(); n++) {
            String baseName = TvText.upperAt(lines, i);
            if (baseName.isEmpty()) break;
            i++;
            String[] parts = TvText.orEmpty(TvText.at(lines, i)).split(",", -1);
            double frameCount = Js.parseInt(parts[0]);
            double rate = parts.length > 1 ? Js.parseInt(parts[1]) : Double.NaN;
            if (!(frameCount >= 1 && frameCount <= 256)) break;
            i++;
            List<String> frames = new ArrayList<>();
            for (int k = 0; k < frameCount && i < lines.size(); k++, i++) frames.add(TvText.upperAt(lines, i));
            if (frames.size() < 2) continue;
            if (!Js.isFinite(rate)) rate = ANIMATION_BASE_RATE;
            animations.add(new TextureAnimation(baseName, frames, rate, ANIMATION_BASE_FPS * (rate / ANIMATION_BASE_RATE)));
        }
        return animations;
    }

    /** A .ANI of {@code animations}. The rate is truncated; characters keep their low byte only. */
    public static byte[] writeAnimations(List<TextureAnimation> animations) {
        StringBuilder text = new StringBuilder().append(animations.size()).append("\r\n");
        for (TextureAnimation a : animations) {
            double rate = a.rate() < 0 ? Math.ceil(a.rate()) : Math.floor(a.rate());
            text.append(a.baseName()).append("\r\n").append(a.frames().size()).append(',').append(Js.string(rate)).append("\r\n");
            for (String frame : a.frames()) text.append(frame).append("\r\n");
        }
        // One byte per code point, as Uint8Array.from walks a string: a surrogate pair gives its first half's low byte.
        int[] points = text.codePoints().toArray();
        byte[] out = new byte[points.length];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Character.toChars(points[i])[0];
        return out;
    }
}
